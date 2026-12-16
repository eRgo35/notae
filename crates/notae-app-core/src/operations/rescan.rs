//! The worker that rescans the library and serializes all index access: on its own thread, or
//! inline on the caller's thread when it calls `OperationController::run_pending`.

use std::collections::{HashMap, HashSet};
use std::sync::atomic::{AtomicBool, AtomicU8, Ordering};
use std::sync::mpsc::{self, Receiver, Sender};
use std::sync::{Arc, Mutex, PoisonError};
use std::thread::{self, JoinHandle};
use std::time::Duration;

use notae_domain::{
    DomainError, IndexStatus, IndexedNote, Layout, NoteId, RelativePdfPath, SIDECAR_FILE,
    SIDECAR_THUMBNAILS, Sha256Digest, SidecarEntry,
};
use notae_index::{
    ApplyInProgress, CatalogError, IndexStore, OcrText, PdfFile, Reconciler, RescanReport,
    SearchScope, refresh_from_sidecar,
};
use web_time::Instant;

use crate::operations::events::{OperationEvent, RescanSummary};
use crate::operations::resolve::{Resolved, resolve};
use crate::pdf_pages::PdfError;
use crate::sidecar::{Sidecar, entry_digest};
use crate::storage::LibraryCatalog;
use crate::text::Failure;
use crate::thumbnails::ThumbnailCache;
use crate::ui::library::LibraryViewModel;
use crate::ui::metadata_editor::{EditableMetadata, MetadataEditor};
use crate::ui::search::{SearchRow, UiError};

const CANCEL_OPEN: u8 = 0;
const CANCEL_REQUESTED: u8 = 1;
const CANCEL_CLOSED: u8 = 2;

/// How long one `run_pending` call of the inline worker runs a scan before it yields: one part.
const SCAN_PART: Duration = Duration::from_millis(50);

/// A `more` for [`RescanJob::step`] that says yes for about `part` from now.
fn for_about(part: Duration) -> impl FnMut() -> bool {
    #[allow(
        clippy::disallowed_methods,
        reason = "web_time: std on native, JS clock on wasm32"
    )]
    let deadline = Instant::now() + part;
    #[allow(
        clippy::disallowed_methods,
        reason = "web_time: std on native, JS clock on wasm32"
    )]
    move || Instant::now() < deadline
}

/// Owns the worker that serializes all index access away from the UI thread.
///
/// `Send` and `Sync`: one thread may wait for events while others send commands.
pub struct OperationController {
    commands: Sender<WorkerCommand>,
    events: Mutex<Receiver<OperationEvent>>,
    busy: Arc<AtomicBool>,
    cancellation: Arc<AtomicU8>,
    worker: Worker,
}

enum Worker {
    /// The worker thread, until it is joined on drop.
    Thread(Option<JoinHandle<()>>),
    /// No thread: [`OperationController::run_pending`] runs the queued commands, and a scan in
    /// parts.
    Inline {
        commands: Mutex<Receiver<WorkerCommand>>,
        events: Sender<OperationEvent>,
        /// `None` once a `Shutdown` has been handled. Boxed: it holds a scan in progress.
        state: Mutex<Option<Box<WorkerState>>>,
        /// How long one part of a scan runs; it always does at least one item.
        part: Duration,
    },
}

/// What the worker owns between commands.
struct WorkerState {
    local: IndexStore,
    catalog: Box<dyn LibraryCatalog + Send>,
    query: String,
    scope: SearchScope,
    thumbnails: Option<ThumbnailCache>,
    /// A scan whose reconciler has started writing, until its last event.
    job: Option<RescanJob>,
}

impl WorkerState {
    fn new(
        local: IndexStore,
        catalog: Box<dyn LibraryCatalog + Send>,
        thumbnails: Option<ThumbnailCache>,
    ) -> Self {
        Self {
            local,
            catalog,
            query: String::new(),
            scope: SearchScope::default(),
            thumbnails,
            job: None,
        }
    }
}

enum WorkerCommand {
    Rescan,
    Search(String, SearchScope),
    /// The add picker's query: searched across every field without changing `Search`'s.
    PickerSearch(String),
    LoadMetadata(String),
    SaveMetadata(EditableMetadata),
    Shutdown,
}

impl OperationController {
    /// Starts an idle worker owning the index and library catalog.
    ///
    /// Construction opens no files and starts no scan; the caller must request
    /// each rescan explicitly.
    ///
    /// # Errors
    /// Returns [`UiError::WorkerStart`] if the background worker cannot be started.
    pub fn new(
        local: IndexStore,
        catalog: Box<dyn LibraryCatalog + Send>,
    ) -> Result<Self, UiError> {
        Self::start(local, catalog, None, None)
    }

    /// Like [`OperationController::new`], also rendering first-page thumbnails into `cache`.
    ///
    /// # Errors
    /// Returns [`UiError::WorkerStart`] if the background worker cannot be started.
    pub fn with_thumbnails(
        local: IndexStore,
        catalog: Box<dyn LibraryCatalog + Send>,
        cache: ThumbnailCache,
    ) -> Result<Self, UiError> {
        Self::start(local, catalog, Some(cache), None)
    }

    /// Like [`OperationController::new`] or [`OperationController::with_thumbnails`], but the
    /// new worker first waits for `previous` to stop, so only one worker writes the index. The
    /// caller is not blocked; `previous` should already be cancelled.
    ///
    /// # Errors
    /// Returns [`UiError::WorkerStart`] if the background worker cannot be started.
    pub(crate) fn after(
        local: IndexStore,
        catalog: Box<dyn LibraryCatalog + Send>,
        thumbnails: Option<ThumbnailCache>,
        previous: Option<Arc<Self>>,
    ) -> Result<Self, UiError> {
        Self::start(local, catalog, thumbnails, previous)
    }

    fn start(
        local: IndexStore,
        catalog: Box<dyn LibraryCatalog + Send>,
        thumbnails: Option<ThumbnailCache>,
        previous: Option<Arc<Self>>,
    ) -> Result<Self, UiError> {
        let (command_tx, command_rx) = mpsc::channel();
        let (event_tx, event_rx) = mpsc::channel();
        let busy = Arc::new(AtomicBool::new(false));
        let cancellation = Arc::new(AtomicU8::new(CANCEL_CLOSED));
        let worker_busy = Arc::clone(&busy);
        let worker_cancellation = Arc::clone(&cancellation);
        let worker = thread::Builder::new()
            .name("notae-index-worker".to_owned())
            .spawn(move || {
                // Dropping the last handle shuts the previous worker down and joins it.
                drop(previous);
                run_worker(
                    local,
                    catalog,
                    command_rx,
                    event_tx,
                    worker_busy,
                    worker_cancellation,
                    thumbnails,
                );
            })
            .map_err(UiError::WorkerStart)?;
        Ok(Self {
            commands: command_tx,
            events: Mutex::new(event_rx),
            busy,
            cancellation,
            worker: Worker::Thread(Some(worker)),
        })
    }

    /// A worker with no thread: commands queue until `run_pending` runs them on the caller's thread.
    pub(crate) fn inline(
        local: IndexStore,
        catalog: Box<dyn LibraryCatalog + Send>,
        thumbnails: Option<ThumbnailCache>,
    ) -> Self {
        let (command_tx, command_rx) = mpsc::channel();
        let (event_tx, event_rx) = mpsc::channel();
        send_stored_layout(&local, &event_tx);
        Self {
            commands: command_tx,
            events: Mutex::new(event_rx),
            busy: Arc::new(AtomicBool::new(false)),
            cancellation: Arc::new(AtomicU8::new(CANCEL_CLOSED)),
            worker: Worker::Inline {
                commands: Mutex::new(command_rx),
                events: event_tx,
                state: Mutex::new(Some(Box::new(WorkerState::new(local, catalog, thumbnails)))),
                part: SCAN_PART,
            },
        }
    }

    /// Sets how long one part of an inline scan runs.
    #[cfg(test)]
    fn set_part_budget(&mut self, budget: Duration) {
        if let Worker::Inline { part, .. } = &mut self.worker {
            *part = budget;
        }
    }

    /// Runs the queued commands in order; `true` when it did any work. A scan runs in parts:
    /// its start (listing, planning) is one part, and then each call runs it on for about
    /// [`SCAN_PART`] (at least one addition or file) and commits what it wrote at once; the
    /// additions end a part, so they are committed before the files are read. While a scan runs
    /// no other command is
    /// taken, as on the threaded worker; they run once it has sent its last event.
    /// A no-op returning `false` for a threaded controller.
    pub(crate) fn run_pending(&self) -> bool {
        let Worker::Inline {
            commands,
            events,
            state,
            part,
        } = &self.worker
        else {
            return false;
        };
        let mut more = for_about(*part);
        let mut state = state.lock().unwrap_or_else(PoisonError::into_inner);
        let commands = commands.lock().unwrap_or_else(PoisonError::into_inner);
        let mut ran = false;
        while let Some(current) = state.as_mut() {
            if let Some(mut job) = current.job.take() {
                if !job.step_in_batch(current, events, &self.busy, &mut more) {
                    current.job = Some(job);
                }
                return true;
            }
            let Ok(command) = commands.try_recv() else {
                break;
            };
            ran = true;
            if !handle(current, command, events, &self.busy, &self.cancellation) {
                *state = None;
            } else if current.job.is_some() {
                // The scan's start was this call's part.
                break;
            }
        }
        ran
    }

    /// Inline controller only, for a library being replaced: drops the scan in progress and runs
    /// the queued metadata saves, so an edit made during a long scan is kept, as the threaded
    /// worker keeps it by running its queue before it stops. The other queued commands (searches,
    /// loads, a scan) belong to the old library and are dropped; the new worker searches and
    /// scans afresh. A no-op for a threaded controller.
    pub(crate) fn finish_edits(&self) {
        let Worker::Inline {
            commands,
            events,
            state,
            ..
        } = &self.worker
        else {
            return;
        };
        let mut state = state.lock().unwrap_or_else(PoisonError::into_inner);
        let commands = commands.lock().unwrap_or_else(PoisonError::into_inner);
        let Some(current) = state.as_mut() else {
            return;
        };
        current.job = None;
        while let Ok(command) = commands.try_recv() {
            if matches!(command, WorkerCommand::SaveMetadata(_)) {
                handle(current, command, events, &self.busy, &self.cancellation);
            }
        }
    }

    /// Inline controller only: runs `f` on the worker's index on the caller's thread (never while
    /// `run_pending` runs, which holds the same lock). `None` for a threaded controller, or once
    /// the inline worker has shut down.
    pub(crate) fn with_index<R>(&self, f: impl FnOnce(&IndexStore) -> R) -> Option<R> {
        let Worker::Inline { state, .. } = &self.worker else {
            return None;
        };
        let state = state.lock().unwrap_or_else(PoisonError::into_inner);
        state.as_ref().map(|state| f(&state.local))
    }

    /// Requests a manual rescan. A second active operation is rejected.
    pub fn start_rescan(&self) -> Result<(), UiError> {
        self.begin_operation()?;
        self.cancellation.store(CANCEL_OPEN, Ordering::Release);
        self.commands.send(WorkerCommand::Rescan).map_err(|_| {
            self.busy.store(false, Ordering::Release);
            self.cancellation.store(CANCEL_CLOSED, Ordering::Release);
            UiError::WorkerStopped
        })
    }

    /// Stops a running scan before reconciliation commits its plan.
    pub fn cancel(&self) -> Result<(), UiError> {
        if !self.busy.load(Ordering::Acquire) {
            return Err(UiError::NoOperationInProgress);
        }
        match self.cancellation.compare_exchange(
            CANCEL_OPEN,
            CANCEL_REQUESTED,
            Ordering::AcqRel,
            Ordering::Acquire,
        ) {
            Ok(_) | Err(CANCEL_REQUESTED) => Ok(()),
            Err(_) => Err(UiError::RescanNotCancellable),
        }
    }

    /// Re-runs the search with `scope` on the worker-owned index.
    pub fn set_search(&self, query: String, scope: SearchScope) -> Result<(), UiError> {
        self.commands
            .send(WorkerCommand::Search(query, scope))
            .map_err(|_| UiError::WorkerStopped)
    }

    /// Searches every field for the add picker; answers with [`OperationEvent::PickerRows`] and
    /// leaves the library's own query and rows alone.
    pub fn search_picker(&self, query: String) -> Result<(), UiError> {
        self.commands
            .send(WorkerCommand::PickerSearch(query))
            .map_err(|_| UiError::WorkerStopped)
    }

    /// Re-runs the search across every field.
    pub fn set_query(&self, query: String) -> Result<(), UiError> {
        self.set_search(query, SearchScope::Everything)
    }

    /// Loads an indexed note into the editor on the index-owning worker.
    pub fn load_metadata(&self, note_key: String) -> Result<(), UiError> {
        self.commands
            .send(WorkerCommand::LoadMetadata(note_key))
            .map_err(|_| UiError::WorkerStopped)
    }

    /// Saves edited metadata on the index-owning worker.
    pub fn save_metadata(&self, metadata: EditableMetadata) -> Result<(), UiError> {
        self.commands
            .send(WorkerCommand::SaveMetadata(metadata))
            .map_err(|_| UiError::WorkerStopped)
    }

    /// Receives one event without blocking the UI loop.
    pub fn try_event(&self) -> Option<OperationEvent> {
        self.events
            .lock()
            .unwrap_or_else(PoisonError::into_inner)
            .try_recv()
            .ok()
    }

    /// Receives one event with a bounded wait; useful to exercise the worker
    /// contract from host tests without polling or sleeping. A stopped worker looks like a
    /// timeout here; [`OperationController::wait_event`] tells the two apart.
    pub fn recv_event_timeout(&self, timeout: Duration) -> Option<OperationEvent> {
        self.wait_event(timeout).ok().flatten()
    }

    /// Waits up to `timeout` for one event; `Ok(None)` when none arrived in time.
    ///
    /// # Errors
    /// [`UiError::WorkerStopped`] once the worker has exited (for example after a panic in a
    /// platform call) and every event it sent has been received.
    pub fn wait_event(&self, timeout: Duration) -> Result<Option<OperationEvent>, UiError> {
        match self
            .events
            .lock()
            .unwrap_or_else(PoisonError::into_inner)
            .recv_timeout(timeout)
        {
            Ok(event) => Ok(Some(event)),
            Err(mpsc::RecvTimeoutError::Timeout) => Ok(None),
            Err(mpsc::RecvTimeoutError::Disconnected) => Err(UiError::WorkerStopped),
        }
    }

    fn begin_operation(&self) -> Result<(), UiError> {
        self.busy
            .compare_exchange(false, true, Ordering::AcqRel, Ordering::Acquire)
            .map(|_| ())
            .map_err(|_| UiError::OperationAlreadyInProgress)
    }
}

impl Drop for OperationController {
    fn drop(&mut self) {
        let _ = self.commands.send(WorkerCommand::Shutdown);
        if let Worker::Thread(worker) = &mut self.worker
            && let Some(worker) = worker.take()
        {
            let _ = worker.join();
        }
    }
}

fn run_worker(
    local: IndexStore,
    catalog: Box<dyn LibraryCatalog + Send>,
    commands: Receiver<WorkerCommand>,
    events: Sender<OperationEvent>,
    busy: Arc<AtomicBool>,
    cancellation: Arc<AtomicU8>,
    thumbnails: Option<ThumbnailCache>,
) {
    send_stored_layout(&local, &events);
    let mut state = WorkerState::new(local, catalog, thumbnails);
    while let Ok(command) = commands.recv() {
        if !handle(&mut state, command, &events, &busy, &cancellation) {
            break;
        }
        // A thread may take its time: the scan runs to its end in one go, in parts only so that
        // each part commits its writes at once.
        if let Some(mut job) = state.job.take() {
            while !job.step_in_batch(&state, &events, &busy, &mut for_about(SCAN_PART)) {}
        }
    }
}

/// Runs one command against the worker's state; `false` on `Shutdown`.
fn handle(
    state: &mut WorkerState,
    command: WorkerCommand,
    events: &Sender<OperationEvent>,
    busy: &AtomicBool,
    cancellation: &AtomicU8,
) -> bool {
    let WorkerState {
        local,
        query,
        scope,
        ..
    } = state;
    match command {
        WorkerCommand::Rescan => {
            state.job = begin_rescan(state, events, busy, cancellation);
        }
        WorkerCommand::Search(next_query, next_scope) => {
            *query = next_query;
            *scope = next_scope;
            match project_rows(local, query, *scope) {
                Ok(rows) => {
                    let query = query.clone();
                    send(events, OperationEvent::SearchRows { query, rows });
                    send_indexed_count(local, events);
                }
                Err(error) => send(
                    events,
                    OperationEvent::Failed {
                        failure: (&error).into(),
                    },
                ),
            }
        }
        WorkerCommand::PickerSearch(query) => {
            match project_rows(local, &query, SearchScope::Everything) {
                Ok(rows) => send(events, OperationEvent::PickerRows { query, rows }),
                Err(error) => send(
                    events,
                    OperationEvent::Failed {
                        failure: (&error).into(),
                    },
                ),
            }
        }
        WorkerCommand::LoadMetadata(note_key) => match MetadataEditor::new(local).load(&note_key) {
            Ok(metadata) => send(events, OperationEvent::MetadataLoaded(metadata)),
            Err(error) => send(
                events,
                OperationEvent::MetadataFailed {
                    failure: (&error).into(),
                },
            ),
        },
        WorkerCommand::SaveMetadata(metadata) => match MetadataEditor::new(local).save(metadata) {
            Ok(()) => match project_rows(local, query, *scope) {
                Ok(rows) => {
                    let query = query.clone();
                    send(events, OperationEvent::MetadataSaved { query, rows });
                    send_indexed_count(local, events);
                }
                Err(error) => send(
                    events,
                    OperationEvent::MetadataFailed {
                        failure: (&error).into(),
                    },
                ),
            },
            Err(error) => send(
                events,
                OperationEvent::MetadataFailed {
                    failure: (&error).into(),
                },
            ),
        },
        WorkerCommand::Shutdown => return false,
    }
    true
}

/// Starts a scan: lists the library, reads its sidecar, resolves and plans, then writes the
/// deletions and the records the index already has. `None` when the scan ended here (cancelled,
/// failed, or the plan could not be written); otherwise the rest of the scan, from the
/// additions on, which [`RescanJob::step`] runs.
fn begin_rescan(
    state: &mut WorkerState,
    events: &Sender<OperationEvent>,
    busy: &AtomicBool,
    cancellation: &AtomicU8,
) -> Option<RescanJob> {
    let WorkerState { local, catalog, .. } = state;
    let catalog = catalog.as_ref();
    send(events, OperationEvent::Started);
    if stop_if_cancelled(cancellation, events, busy) {
        return None;
    }
    // The sidecar is read after the listing, which refreshes the platform's view of the folder.
    let listed = catalog.list().and_then(|listed| {
        let rejected = catalog.take_rejected_paths();
        let sidecar = read_sidecar(catalog)?;
        Ok((listed, rejected, sidecar))
    });
    let (listed, rejected, (sidecar, sidecar_ignored)) = match listed {
        Ok(listed) => listed,
        Err(error) => {
            fail_catalog(cancellation, events, busy, &error);
            return None;
        }
    };
    if stop_if_cancelled(cancellation, events, busy) {
        return None;
    }
    let Resolved {
        files,
        unchanged,
        sidecar: matched,
        apply: to_apply,
    } = match resolve(local, catalog, listed, sidecar.as_ref(), &|| {
        cancellation.load(Ordering::Acquire) == CANCEL_REQUESTED
    }) {
        Ok(Some(resolved)) => resolved,
        Ok(None) => {
            stop_if_cancelled(cancellation, events, busy);
            return None;
        }
        Err(error) => {
            fail_catalog(cancellation, events, busy, &error);
            return None;
        }
    };
    if stop_if_cancelled(cancellation, events, busy) {
        return None;
    }

    let numbers = matched
        .iter()
        .filter_map(|(path, entry)| Some((path.clone(), NoteId::new(entry.number?))))
        .collect();
    let plan = match Reconciler::plan_with_numbers(local, &files, &numbers) {
        Ok(plan) => plan,
        Err(error) => {
            cancellation.store(CANCEL_CLOSED, Ordering::Release);
            busy.store(false, Ordering::Release);
            send(
                events,
                OperationEvent::Failed {
                    failure: (&error).into(),
                },
            );
            return None;
        }
    };
    if stop_if_cancelled(cancellation, events, busy) {
        return None;
    }

    send(events, OperationEvent::Indexing { total: files.len() });
    let failures = plan
        .failures()
        .iter()
        .map(|failure| (failure.path().as_str().to_owned(), failure.to_string()))
        .collect();
    if cancellation
        .compare_exchange(
            CANCEL_OPEN,
            CANCEL_CLOSED,
            Ordering::AcqRel,
            Ordering::Acquire,
        )
        .is_err()
    {
        if !stop_if_cancelled(cancellation, events, busy) {
            busy.store(false, Ordering::Release);
            send(
                events,
                OperationEvent::Failed {
                    failure: Failure::CancellationStateClosed,
                },
            );
        }
        return None;
    }
    // A sidecar that cannot be read says nothing about the sections, so they stay, unless the index
    // still holds another library's: then it has none of these scores.
    let keep_layout = sidecar_ignored
        && files
            .iter()
            .filter_map(PdfFile::fingerprint)
            .any(|file| matches!(local.get_by_hash(&file.sha256()), Ok(Some(_))));
    match Reconciler::begin_apply(plan, local) {
        Ok(applying) => Some(RescanJob {
            files,
            unchanged,
            matched,
            to_apply,
            sidecar,
            sidecar_ignored,
            keep_layout,
            rejected,
            failures,
            adding: Some(applying),
            summary: RescanSummary::default(),
            layout: None,
            next: 0,
        }),
        Err(error) => {
            busy.store(false, Ordering::Release);
            send(
                events,
                OperationEvent::Failed {
                    failure: (&error).into(),
                },
            );
            None
        }
    }
}

/// The rest of a scan once the reconciler has started writing: its additions, then the pass
/// over every file, then the last events. Cancel is refused from here on.
struct RescanJob {
    files: Vec<PdfFile>,
    unchanged: HashSet<RelativePdfPath>,
    matched: HashMap<RelativePdfPath, SidecarEntry>,
    to_apply: HashSet<RelativePdfPath>,
    sidecar: Option<Sidecar>,
    sidecar_ignored: bool,
    keep_layout: bool,
    rejected: Vec<String>,
    /// Why the plan gave up on a file, by path.
    failures: HashMap<String, String>,
    /// The additions still to write; `None` once they are written.
    adding: Option<ApplyInProgress>,
    summary: RescanSummary,
    layout: Option<Layout>,
    /// The next file of the pass over the files.
    next: usize,
}

impl RescanJob {
    /// [`step`](Self::step) with the part's writes in one batch: one commit for the part rather
    /// than one per record, each a sync of the index file. A part a crash loses is scanned again.
    /// The last part commits before the scan's last events, so a scan reported done is stored.
    fn step_in_batch(
        &mut self,
        state: &WorkerState,
        events: &Sender<OperationEvent>,
        busy: &AtomicBool,
        more: &mut dyn FnMut() -> bool,
    ) -> bool {
        let batch = state.local.batch();
        if let Err(error) = &batch {
            eprintln!("notae: the scan writes without a batch: {error}");
        }
        let done = self.step(state, events, more);
        if let Ok(batch) = batch
            && let Err(error) = batch.commit()
        {
            eprintln!("notae: cannot commit a part of the scan; the next scan redoes it: {error}");
        }
        if done {
            self.complete(state, events, busy);
        }
        done
    }

    /// Runs the scan on while `more()` says so, and at least one addition or file; `true` once
    /// every file is done and only [`complete`](Self::complete) is left. It also stops once the
    /// additions are written, before the pass over the files.
    fn step(
        &mut self,
        state: &WorkerState,
        events: &Sender<OperationEvent>,
        more: &mut dyn FnMut() -> bool,
    ) -> bool {
        let local = &state.local;
        if let Some(applying) = &mut self.adding {
            if !applying.add(local, more) {
                return false;
            }
            if let Some(applying) = self.adding.take() {
                self.added(local, events, &applying.finish());
            }
            // The part ends here, so its batch commits the new rows and the layout before the
            // slow pass over the files: a process killed there leaves them.
            if !self.files.is_empty() {
                return false;
            }
        }
        while self.next < self.files.len() {
            self.index_file(state, events);
            self.next += 1;
            if self.next < self.files.len() && !more() {
                return false;
            }
        }
        true
    }

    /// Bookkeeping once the reconciler wrote everything, before the slow pass over the files.
    fn added(
        &mut self,
        local: &IndexStore,
        events: &Sender<OperationEvent>,
        report: &RescanReport,
    ) {
        for conflict in report.conflicts() {
            eprintln!(
                "notae: number {} stays with {}, {} also wants it",
                conflict.id(),
                conflict.existing(),
                conflict.conflicting()
            );
        }
        // Before the slow pass over the files: a process killed there leaves the new rows with
        // their own layout.
        self.layout = if self.keep_layout {
            stored_layout(local)
        } else {
            let layout = self.sidecar.as_ref().and_then(Sidecar::layout).cloned();
            if let Err(error) = store_layout(local, layout.as_ref()) {
                eprintln!("notae: cannot store the library layout: {error}");
            }
            layout
        };
        // What an entry gave goes with it. A sidecar that cannot be read says nothing about
        // what the library still has.
        let kept = self
            .files
            .iter()
            .filter(|file| self.matched.contains_key(file.path()))
            .filter_map(|file| Some(file.fingerprint()?.sha256()));
        if !self.sidecar_ignored
            && let Err(error) = local.keep_sidecar_data(kept)
        {
            eprintln!("notae: cannot clear what dropped sidecar entries gave: {error}");
        }
        if !self.files.is_empty() {
            send(
                events,
                OperationEvent::RescanFinalizing {
                    total: self.files.len(),
                },
            );
        }
        self.summary = RescanSummary {
            added: report.additions().len(),
            updated: report.updates().len(),
            moved: report.moves().len(),
            deleted: report.deletions().len(),
            conflicts: report.conflicts().len(),
            failures: report.failures().len() + self.rejected.len(),
            sidecar_ignored: self.sidecar_ignored,
            package_problems: self
                .sidecar
                .as_ref()
                .map_or(0, |sidecar| sidecar.package_problems(self.matched.len())),
        };
        for path in std::mem::take(&mut self.rejected) {
            let reason = DomainError::InvalidRelativePath(path.clone()).to_string();
            send(events, OperationEvent::FileFailed { path, reason });
        }
    }

    /// The text, sidecar entry and thumbnail of the file at `next`.
    fn index_file(&mut self, state: &WorkerState, events: &Sender<OperationEvent>) {
        let local = &state.local;
        let catalog = state.catalog.as_ref();
        let index = self.next;
        let Some(file) = self.files.get(index) else {
            return;
        };
        let path = file.path().as_str().to_owned();
        let plan_failure = self.failures.get(&path).cloned();
        let entry = self.matched.get(file.path());
        let mut applied = false;
        let failure = plan_failure.clone().or_else(|| {
            let outcome = match entry {
                // An entry applied before keeps its text: the note needs nothing.
                Some(entry) if !self.to_apply.contains(file.path()) => finished(local, file)
                    .and_then(|done| {
                        if done {
                            Ok(None)
                        } else {
                            apply_sidecar_entry(local, catalog, file, entry)
                                .map(|(_, failure)| failure)
                        }
                    }),
                Some(entry) => {
                    apply_sidecar_entry(local, catalog, file, entry).map(|(done, failure)| {
                        applied = done;
                        failure
                    })
                }
                None if self.unchanged.contains(file.path()) => Ok(None),
                None => apply_pdf_text_layer(local, catalog, file),
            };
            outcome.unwrap_or_else(|error| Some(error.to_string()))
        });
        // An unchanged file renders only when its cached thumbnail went missing.
        if let (Some(cache), Some(fingerprint)) = (state.thumbnails.as_ref(), file.fingerprint()) {
            let key = fingerprint.sha256().to_string();
            let rendered = match entry {
                Some(_) => copy_sidecar_thumbnail(catalog, cache, file, &key),
                None => cache.ensure(&key, |out| catalog.render_thumbnail(file.path(), out)),
            };
            if let Err(error) = rendered {
                eprintln!("notae: no thumbnail for {path}: {error}");
            }
        }
        if let (Some(entry), true, None) = (entry, applied, &failure)
            && let Err(error) = local.set_sidecar_digest(file.path(), &entry_digest(entry))
        {
            eprintln!("notae: cannot record the sidecar entry for {path}: {error}");
        }
        if let Some(reason) = failure {
            if plan_failure.is_none() {
                self.summary.failures += 1;
            }
            send(events, OperationEvent::FileFailed { path, reason });
        } else {
            send(events, OperationEvent::FileSucceeded { path });
        }
        send(
            events,
            OperationEvent::Progress {
                completed: index + 1,
                total: self.files.len(),
            },
        );
    }

    /// Prunes the thumbnails and sends the scan's last events.
    fn complete(
        &mut self,
        state: &WorkerState,
        events: &Sender<OperationEvent>,
        busy: &AtomicBool,
    ) {
        let local = &state.local;
        if let Some(cache) = &state.thumbnails
            && let Ok(notes) = local.list_all()
        {
            let keep = notes
                .iter()
                .map(|note| note.fingerprint().sha256().to_string())
                .collect();
            if let Err(error) = cache.prune(&keep) {
                eprintln!("notae: cannot prune thumbnails: {error}");
            }
        }
        let last = match project_rows(local, &state.query, state.scope) {
            Ok(rows) => {
                // Publish the whole-library count before `Completed`, which must stay the last
                // event of a successful rescan.
                send_indexed_count(local, events);
                send(events, OperationEvent::LibraryLayout(self.layout.take()));
                OperationEvent::Completed {
                    summary: self.summary,
                    query: state.query.clone(),
                    rows,
                }
            }
            Err(error) => OperationEvent::Failed {
                failure: (&error).into(),
            },
        };
        // `busy` clears before the last event goes out, so a scan requested on seeing it is
        // accepted.
        busy.store(false, Ordering::Release);
        send(events, last);
    }
}

/// Ends a scan whose listing, sidecar read or hashing failed.
fn fail_catalog(
    cancellation: &AtomicU8,
    events: &Sender<OperationEvent>,
    busy: &AtomicBool,
    error: &CatalogError,
) {
    cancellation.store(CANCEL_CLOSED, Ordering::Release);
    busy.store(false, Ordering::Release);
    send(
        events,
        OperationEvent::Failed {
            failure: error.into(),
        },
    );
}

/// Reads and parses the library's sidecar: `(None, false)` when there is none, `(None, true)`
/// when it cannot be read or parsed.
///
/// # Errors
/// [`CatalogError::PermissionLost`] when the grant was revoked.
fn read_sidecar(catalog: &dyn LibraryCatalog) -> Result<(Option<Sidecar>, bool), CatalogError> {
    let bytes = match catalog.read_file(SIDECAR_FILE) {
        Ok(Some(bytes)) => bytes,
        Ok(None) => return Ok((None, false)),
        Err(CatalogError::PermissionLost) => return Err(CatalogError::PermissionLost),
        Err(error) => {
            eprintln!("notae: ignoring {SIDECAR_FILE}: {error}");
            return Ok((None, true));
        }
    };
    match Sidecar::parse(&bytes) {
        Ok(sidecar) => Ok((Some(sidecar), false)),
        Err(error) => {
            eprintln!("notae: ignoring {SIDECAR_FILE}: {error}");
            Ok((None, true))
        }
    }
}

/// Applies a sidecar entry's metadata and text to the note of `file`.
///
/// Returns whether the entry was written, and the reason the file failed, if it did: a value the
/// metadata rejects, or the PDF's own text layer failing when the entry has no text. The plan
/// already gave the note the entry's number, unless another score has it: the note then keeps its
/// own and every scan tries again. A note marked as a note-number conflict stays marked, and the
/// entry applies again once the conflict is resolved.
fn apply_sidecar_entry(
    local: &IndexStore,
    catalog: &dyn LibraryCatalog,
    file: &PdfFile,
    entry: &SidecarEntry,
) -> Result<(bool, Option<String>), UiError> {
    let Some(fingerprint) = file.fingerprint() else {
        return Ok((false, None));
    };
    let Some(note) = local.get_by_hash(&fingerprint.sha256())? else {
        return Ok((false, None));
    };
    let conflict = note.status() == IndexStatus::DuplicateIdConflict;
    let described = SidecarEntry {
        number: entry
            .number
            .filter(|number| !conflict && note.id() == Some(NoteId::new(*number))),
        ..entry.clone()
    };
    let metadata = match refresh_from_sidecar(note.metadata(), &described) {
        Ok((metadata, _)) => metadata,
        Err(error) => return Ok((false, Some(error.to_string()))),
    };
    // An invalid part is none; the scan's summary counts it.
    local.set_modern_from_page(&fingerprint.sha256(), entry.split().ok().flatten())?;
    local.set_page_sets(
        &fingerprint.sha256(),
        entry.page_sets().ok().flatten().as_ref(),
    )?;
    local.set_notation(&fingerprint.sha256(), entry.notation().ok().flatten())?;
    local.set_versions(&fingerprint.sha256(), entry.versions().ok().flatten())?;
    let updated = IndexedNote::new(note.path().clone(), note.fingerprint().clone(), metadata);
    let text = entry
        .text
        .as_deref()
        .map(OcrText::new)
        .filter(|text| !text.text().is_empty());
    if let Some(text) = text {
        let status = if conflict {
            IndexStatus::DuplicateIdConflict
        } else {
            IndexStatus::Ready
        };
        local.reindex_note_with_ocr(&updated.with_status(status), Some(&text))?;
        Ok((true, None))
    } else {
        local.reindex_note(&updated.with_status(note.status()))?;
        Ok((true, apply_pdf_text_layer(local, catalog, file)?))
    }
}

/// Whether the note of `file` finished indexing: [`IndexStatus::Ready`] or
/// [`IndexStatus::OcrPending`], the statuses a rescan leaves alone.
fn finished(local: &IndexStore, file: &PdfFile) -> Result<bool, UiError> {
    let Some(fingerprint) = file.fingerprint() else {
        return Ok(false);
    };
    Ok(local
        .get_by_hash(&fingerprint.sha256())?
        .is_some_and(|note| matches!(note.status(), IndexStatus::Ready | IndexStatus::OcrPending)))
}

/// Stores the sidecar's thumbnail for `key` in `cache` unless it has one, rendering the PDF
/// when the sidecar has none.
fn copy_sidecar_thumbnail(
    catalog: &dyn LibraryCatalog,
    cache: &ThumbnailCache,
    file: &PdfFile,
    key: &str,
) -> Result<Option<String>, PdfError> {
    if let Some(locator) = cache.locator(key) {
        return Ok(Some(locator));
    }
    let served = catalog
        .read_file(&format!("{SIDECAR_THUMBNAILS}/{key}.png"))
        .map_err(|error| PdfError::Platform(error.to_string()))?;
    match served {
        Some(bytes) => {
            cache.store(key, &bytes)?;
            Ok(cache.locator(key))
        }
        None => cache.ensure(key, |out| catalog.render_thumbnail(file.path(), out)),
    }
}

fn stop_if_cancelled(
    cancellation: &AtomicU8,
    events: &Sender<OperationEvent>,
    busy: &AtomicBool,
) -> bool {
    if cancellation.load(Ordering::Acquire) != CANCEL_REQUESTED {
        return false;
    }
    cancellation.store(CANCEL_CLOSED, Ordering::Release);
    busy.store(false, Ordering::Release);
    send(events, OperationEvent::Canceled);
    true
}

fn apply_pdf_text_layer(
    local: &IndexStore,
    catalog: &dyn LibraryCatalog,
    file: &PdfFile,
) -> Result<Option<String>, UiError> {
    let Some(fingerprint) = file.fingerprint() else {
        return Ok(None);
    };
    let written = write_text_layer(local, &fingerprint.sha256(), || {
        catalog.extract_text_layer(file.path())
    })?;
    Ok(written.flatten().map(|error| error.to_string()))
}

/// Applies text the host read from the PDF: `classify_text_layer(Ok(Some(text)), has_existing)`
/// then the same writes as `apply_pdf_text_layer`. `Ok(false)` when no note has `hash`, or its
/// note is a duplicate-ID conflict, which a scan leaves alone too.
pub(crate) fn apply_host_text(
    local: &IndexStore,
    hash: &Sha256Digest,
    text: String,
) -> Result<bool, UiError> {
    Ok(write_text_layer(local, hash, || Ok(Some(text)))?.is_some())
}

/// Classifies the text `extract` reads for the note with `hash` and stores it with the status
/// it implies, keeping searchable text already stored. `None` when there is no note to write
/// (absent, or a duplicate-ID conflict), so `extract` is not called; otherwise the extraction
/// failure, if any.
fn write_text_layer(
    local: &IndexStore,
    hash: &Sha256Digest,
    extract: impl FnOnce() -> Result<Option<String>, PdfError>,
) -> Result<Option<Option<PdfError>>, UiError> {
    let Some(note) = local.get_by_hash(hash)? else {
        return Ok(None);
    };
    if note.status() == IndexStatus::DuplicateIdConflict {
        return Ok(None);
    }

    let existing_text = local.ocr_text(hash)?;
    let has_existing_searchable_text = existing_text
        .as_ref()
        .is_some_and(|text| !text.text().is_empty());
    let outcome = crate::pdf_pages::classify_text_layer(extract(), has_existing_searchable_text);
    let updated = note.with_status(outcome.status);
    if let Some(text) = outcome.text {
        local.reindex_note_with_ocr(&updated, Some(&OcrText::new(text)))?;
    } else {
        local.reindex_note(&updated)?;
    }
    Ok(Some(outcome.failure))
}

fn project_rows(
    local: &IndexStore,
    query: &str,
    scope: SearchScope,
) -> Result<Vec<SearchRow>, UiError> {
    let mut view_model = LibraryViewModel::new(local);
    view_model.set_query(query.to_owned());
    view_model.set_scope(scope);
    view_model.search()
}

/// Keeps the scanned library's layout with its rows, for the next start.
fn store_layout(local: &IndexStore, layout: Option<&Layout>) -> Result<(), UiError> {
    let text = layout.and_then(|layout| serde_json::to_string(layout).ok());
    Ok(local.set_library_layout(text.as_deref())?)
}

/// Publishes the layout stored with the index's rows, if any, before the worker's first rows.
fn send_stored_layout(local: &IndexStore, events: &Sender<OperationEvent>) {
    if let Some(layout) = stored_layout(local) {
        send(events, OperationEvent::LibraryLayout(Some(layout)));
    }
}

fn stored_layout(local: &IndexStore) -> Option<Layout> {
    match local.library_layout() {
        Ok(text) => text.and_then(|text| serde_json::from_str(&text).ok()),
        Err(error) => {
            eprintln!("notae: cannot read the library layout: {error}");
            None
        }
    }
}

/// Publishes the whole-library size, which filtered row projections cannot provide.
fn send_indexed_count(local: &IndexStore, events: &Sender<OperationEvent>) {
    match local.note_count() {
        Ok(count) => send(events, OperationEvent::IndexedCount(count)),
        Err(error) => eprintln!("notae: cannot count indexed scores: {error}"),
    }
}

fn send(events: &Sender<OperationEvent>, event: OperationEvent) {
    let _ = events.send(event);
}

#[cfg(test)]
mod tests {
    use super::*;

    use std::thread::ThreadId;

    use notae_domain::{PdfFingerprint, RelativePdfPath, Sha256Digest};
    use notae_index::PdfCatalog;
    use sha2::{Digest, Sha256};

    /// Two readable PDFs; records the thread of every listing.
    struct ThreadCatalog {
        threads: Arc<Mutex<Vec<ThreadId>>>,
    }

    impl PdfCatalog for ThreadCatalog {
        fn enumerate(&self) -> Result<Vec<PdfFile>, CatalogError> {
            self.threads.lock().unwrap().push(thread::current().id());
            Ok(["a.pdf", "b.pdf"]
                .into_iter()
                .map(|path| {
                    PdfFile::new(
                        RelativePdfPath::new(path).unwrap(),
                        PdfFingerprint::new(
                            Sha256Digest::from_bytes(Sha256::digest(path.as_bytes()).into()),
                            5,
                            None,
                        ),
                        path.to_owned(),
                    )
                })
                .collect())
        }
    }

    impl LibraryCatalog for ThreadCatalog {}

    fn inline_controller() -> (OperationController, Arc<Mutex<Vec<ThreadId>>>) {
        let threads = Arc::new(Mutex::new(Vec::new()));
        let catalog = ThreadCatalog {
            threads: Arc::clone(&threads),
        };
        let controller = OperationController::inline(
            IndexStore::open(":memory:").unwrap(),
            Box::new(catalog),
            None,
        );
        (controller, threads)
    }

    fn drain(controller: &OperationController) -> Vec<OperationEvent> {
        std::iter::from_fn(|| controller.try_event()).collect()
    }

    #[test]
    fn an_inline_worker_does_nothing_until_run_pending() {
        let (controller, _) = inline_controller();
        controller.start_rescan().unwrap();
        assert!(controller.try_event().is_none());

        // The scan's start is one part, its additions another, and the pass over the files a third.
        assert!(controller.run_pending());
        assert!(controller.run_pending());
        assert!(controller.run_pending());
        let events = drain(&controller);
        assert!(matches!(events.first(), Some(OperationEvent::Started)));
        assert!(
            matches!(events.last(), Some(OperationEvent::Completed { rows, .. }) if rows.len() == 2),
            "{events:?}"
        );
        assert!(!controller.run_pending());
    }

    #[test]
    fn an_inline_worker_runs_on_the_calling_thread() {
        let (controller, threads) = inline_controller();
        controller.start_rescan().unwrap();
        controller.run_pending();

        let threads = threads.lock().unwrap().clone();
        assert!(!threads.is_empty());
        assert!(threads.iter().all(|id| *id == thread::current().id()));
    }

    #[test]
    fn a_cancel_before_run_pending_cancels_the_queued_rescan() {
        let (controller, _) = inline_controller();
        controller.start_rescan().unwrap();
        controller.cancel().unwrap();
        controller.run_pending();

        let events = drain(&controller);
        assert!(
            matches!(events.last(), Some(OperationEvent::Canceled)),
            "{events:?}"
        );
    }

    /// `count` readable PDFs.
    struct ManyCatalog(usize);

    impl PdfCatalog for ManyCatalog {
        fn enumerate(&self) -> Result<Vec<PdfFile>, CatalogError> {
            Ok((0..self.0)
                .map(|number| {
                    let path = format!("{number:02} - Piece.pdf");
                    PdfFile::new(
                        RelativePdfPath::new(&path).unwrap(),
                        PdfFingerprint::new(
                            Sha256Digest::from_bytes(Sha256::digest(path.as_bytes()).into()),
                            5,
                            None,
                        ),
                        path,
                    )
                })
                .collect())
        }
    }

    impl LibraryCatalog for ManyCatalog {}

    #[test]
    fn an_inline_scan_runs_in_parts_and_queued_commands_wait_for_it() {
        let mut controller = OperationController::inline(
            IndexStore::open(":memory:").unwrap(),
            Box::new(ManyCatalog(20)),
            None,
        );
        // Every part does the least it may: one item.
        controller.set_part_budget(Duration::ZERO);
        controller.start_rescan().unwrap();

        assert!(controller.run_pending());
        let first = drain(&controller);
        assert!(matches!(first.first(), Some(OperationEvent::Started)));
        assert!(
            first
                .iter()
                .any(|event| matches!(event, OperationEvent::Indexing { total: 20 })),
            "{first:?}"
        );
        assert!(
            !first
                .iter()
                .any(|event| matches!(event, OperationEvent::Completed { .. })),
            "{first:?}"
        );
        // The reconciler is about to write: too late to cancel.
        assert!(matches!(
            controller.cancel(),
            Err(UiError::RescanNotCancellable)
        ));
        controller
            .set_search(String::new(), SearchScope::default())
            .unwrap();

        let mut parts = vec![first];
        while controller.run_pending() {
            parts.push(drain(&controller));
            assert!(parts.len() < 1000, "the scan never finished");
        }
        let with_progress = parts
            .iter()
            .filter(|part| {
                part.iter()
                    .any(|event| matches!(event, OperationEvent::Progress { .. }))
            })
            .count();
        assert!(with_progress > 1, "{parts:?}");
        let events: Vec<OperationEvent> = parts.into_iter().flatten().collect();
        let completed = events
            .iter()
            .position(
                |event| matches!(event, OperationEvent::Completed { rows, .. } if rows.len() == 20),
            )
            .expect("the scan completed");
        let searched = events
            .iter()
            .position(|event| matches!(event, OperationEvent::SearchRows { .. }))
            .expect("the queued search ran");
        assert!(completed < searched, "{events:?}");
    }

    /// [`ManyCatalog`] whose count can change between scans.
    struct GrowingCatalog(Arc<std::sync::atomic::AtomicUsize>);

    impl PdfCatalog for GrowingCatalog {
        fn enumerate(&self) -> Result<Vec<PdfFile>, CatalogError> {
            ManyCatalog(self.0.load(Ordering::Acquire)).enumerate()
        }
    }

    impl LibraryCatalog for GrowingCatalog {}

    #[test]
    fn a_replaced_inline_worker_keeps_a_metadata_save_queued_behind_its_scan() {
        let count = Arc::new(std::sync::atomic::AtomicUsize::new(1));
        let mut controller = OperationController::inline(
            IndexStore::open(":memory:").unwrap(),
            Box::new(GrowingCatalog(Arc::clone(&count))),
            None,
        );
        controller.set_part_budget(Duration::ZERO);
        controller.start_rescan().unwrap();
        while controller.run_pending() {}
        let key = Sha256Digest::from_bytes(Sha256::digest(b"00 - Piece.pdf").into()).to_string();
        let mut edited = controller
            .with_index(|local| MetadataEditor::new(local).load(&key))
            .unwrap()
            .unwrap();

        // A long scan is part way when the user saves an edit, and then the library is replaced.
        count.store(20, Ordering::Release);
        controller.start_rescan().unwrap();
        assert!(controller.run_pending());
        edited.title = "Edited".to_owned();
        controller.save_metadata(edited).unwrap();
        controller.finish_edits();

        let saved = controller
            .with_index(|local| MetadataEditor::new(local).load(&key))
            .unwrap()
            .unwrap();
        assert_eq!(saved.title, "Edited");
    }

    /// [`ManyCatalog`] with a text layer in every PDF. Before it hands over a text, it records how
    /// many texts a second connection to the index at `file` sees: the ones committed.
    struct CommitWatchingCatalog {
        many: ManyCatalog,
        file: std::path::PathBuf,
        committed: Arc<Mutex<Vec<usize>>>,
    }

    impl PdfCatalog for CommitWatchingCatalog {
        fn enumerate(&self) -> Result<Vec<PdfFile>, CatalogError> {
            self.many.enumerate()
        }
    }

    impl LibraryCatalog for CommitWatchingCatalog {
        fn extract_text_layer(&self, path: &RelativePdfPath) -> Result<Option<String>, PdfError> {
            let other = rusqlite::Connection::open(&self.file).unwrap();
            let texts: i64 = other
                .query_row(
                    "SELECT count(*) FROM notes WHERE ocr_text <> ''",
                    [],
                    |row| row.get(0),
                )
                .unwrap();
            self.committed
                .lock()
                .unwrap()
                .push(usize::try_from(texts).unwrap());
            Ok(Some(format!("Words of {path}")))
        }
    }

    /// Scans `count` PDFs with text through a controller made by `start`, and returns how many
    /// texts were committed as each file's text was read, and at the end.
    fn committed_during_scan(
        count: usize,
        start: impl FnOnce(IndexStore, Box<dyn LibraryCatalog + Send>) -> OperationController,
    ) -> (Vec<usize>, usize) {
        let dir = tempfile::tempdir().unwrap();
        let file = dir.path().join("index.sqlite");
        let committed = Arc::new(Mutex::new(Vec::new()));
        let catalog = CommitWatchingCatalog {
            many: ManyCatalog(count),
            file: file.clone(),
            committed: Arc::clone(&committed),
        };
        let controller = start(IndexStore::open(&file).unwrap(), Box::new(catalog));
        controller.start_rescan().unwrap();
        while controller.run_pending() {}
        loop {
            match controller.wait_event(Duration::from_secs(10)).unwrap() {
                Some(OperationEvent::Completed { .. }) => break,
                Some(OperationEvent::Failed { failure }) => panic!("{failure:?}"),
                Some(_) => {}
                None => panic!("the scan never completed"),
            }
        }
        drop(controller);
        let at_end: i64 = rusqlite::Connection::open(&file)
            .unwrap()
            .query_row(
                "SELECT count(*) FROM notes WHERE ocr_text <> ''",
                [],
                |row| row.get(0),
            )
            .unwrap();
        let seen = committed.lock().unwrap().clone();
        (seen, usize::try_from(at_end).unwrap())
    }

    /// Whether some file's text was read while the text written before it in the scan was not
    /// yet committed: whether a part of the scan commits its writes together.
    fn committed_in_parts(seen: &[usize]) -> bool {
        seen.iter()
            .enumerate()
            .any(|(written, &committed)| committed < written)
    }

    #[test]
    fn an_inline_scan_commits_each_part_at_once() {
        let (seen, at_end) = committed_during_scan(8, |local, catalog| {
            OperationController::inline(local, catalog, None)
        });
        assert_eq!(seen.len(), 8);
        assert!(committed_in_parts(&seen), "{seen:?}");
        assert_eq!(at_end, 8);
    }

    #[test]
    fn a_threaded_scan_commits_each_part_at_once() {
        let (seen, at_end) = committed_during_scan(8, |local, catalog| {
            OperationController::new(local, catalog).unwrap()
        });
        assert_eq!(seen.len(), 8);
        assert!(committed_in_parts(&seen), "{seen:?}");
        assert_eq!(at_end, 8);
    }

    #[test]
    fn the_controller_stays_send_and_sync() {
        fn assert_send_sync<T: Send + Sync>() {}
        assert_send_sync::<OperationController>();
    }
}
