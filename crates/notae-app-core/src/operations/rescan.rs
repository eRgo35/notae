//! The worker that rescans the library and serializes all index access: on its own thread, or
//! inline on the caller's thread when it calls `OperationController::run_pending`.

use std::sync::atomic::{AtomicBool, AtomicU8, Ordering};
use std::sync::mpsc::{self, Receiver, Sender};
use std::sync::{Arc, Mutex, PoisonError};
use std::thread::{self, JoinHandle};
use std::time::Duration;

use notae_domain::{
    DomainError, IndexStatus, IndexedNote, Layout, NoteId, SIDECAR_FILE, SIDECAR_THUMBNAILS,
    Sha256Digest, SidecarEntry,
};
use notae_index::{
    CatalogError, IndexStore, OcrText, PdfFile, Reconciler, SearchScope, refresh_from_sidecar,
};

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
    /// No thread: [`OperationController::run_pending`] runs the queued commands.
    Inline {
        commands: Mutex<Receiver<WorkerCommand>>,
        events: Sender<OperationEvent>,
        /// `None` once a `Shutdown` has been handled.
        state: Mutex<Option<WorkerState>>,
    },
}

/// What the worker owns between commands.
struct WorkerState {
    local: IndexStore,
    catalog: Box<dyn LibraryCatalog + Send>,
    query: String,
    scope: SearchScope,
    thumbnails: Option<ThumbnailCache>,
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
                state: Mutex::new(Some(WorkerState::new(local, catalog, thumbnails))),
            },
        }
    }

    /// Runs every queued command to completion, in order; `true` when it ran any.
    /// A no-op returning `false` for a threaded controller.
    pub(crate) fn run_pending(&self) -> bool {
        let Worker::Inline {
            commands,
            events,
            state,
        } = &self.worker
        else {
            return false;
        };
        let mut state = state.lock().unwrap_or_else(PoisonError::into_inner);
        let commands = commands.lock().unwrap_or_else(PoisonError::into_inner);
        let mut ran = false;
        while let Some(current) = state.as_mut() {
            let Ok(command) = commands.try_recv() else {
                break;
            };
            ran = true;
            if !handle(current, command, events, &self.busy, &self.cancellation) {
                *state = None;
            }
        }
        ran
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
        catalog,
        query,
        scope,
        thumbnails,
    } = state;
    match command {
        WorkerCommand::Rescan => run_rescan(
            local,
            catalog.as_ref(),
            events,
            busy,
            cancellation,
            query,
            *scope,
            thumbnails.as_ref(),
        ),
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

#[allow(
    clippy::too_many_arguments,
    reason = "worker state is passed explicitly"
)]
fn run_rescan(
    local: &mut IndexStore,
    catalog: &dyn LibraryCatalog,
    events: &Sender<OperationEvent>,
    busy: &AtomicBool,
    cancellation: &AtomicU8,
    query: &str,
    scope: SearchScope,
    thumbnails: Option<&ThumbnailCache>,
) {
    send(events, OperationEvent::Started);
    if stop_if_cancelled(cancellation, events, busy) {
        return;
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
            return;
        }
    };
    if stop_if_cancelled(cancellation, events, busy) {
        return;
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
            return;
        }
        Err(error) => {
            fail_catalog(cancellation, events, busy, &error);
            return;
        }
    };
    if stop_if_cancelled(cancellation, events, busy) {
        return;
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
            return;
        }
    };
    if stop_if_cancelled(cancellation, events, busy) {
        return;
    }

    send(events, OperationEvent::Indexing { total: files.len() });
    let failures: std::collections::HashMap<_, _> = plan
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
        return;
    }
    // A sidecar that cannot be read says nothing about the sections, so they stay, unless the index
    // still holds another library's: then it has none of these scores.
    let keep_layout = sidecar_ignored
        && files
            .iter()
            .filter_map(PdfFile::fingerprint)
            .any(|file| matches!(local.get_by_hash(&file.sha256()), Ok(Some(_))));
    // `busy` clears before the last event goes out, so a scan requested on seeing it is accepted.
    let last = match Reconciler::apply(plan, local) {
        Ok(report) => {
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
            let layout = if keep_layout {
                stored_layout(local)
            } else {
                let layout = sidecar.as_ref().and_then(Sidecar::layout).cloned();
                if let Err(error) = store_layout(local, layout.as_ref()) {
                    eprintln!("notae: cannot store the library layout: {error}");
                }
                layout
            };
            // What an entry gave goes with it. A sidecar that cannot be read says nothing about
            // what the library still has.
            let kept = files
                .iter()
                .filter(|file| matched.contains_key(file.path()))
                .filter_map(|file| Some(file.fingerprint()?.sha256()));
            if !sidecar_ignored && let Err(error) = local.keep_sidecar_data(kept) {
                eprintln!("notae: cannot clear what dropped sidecar entries gave: {error}");
            }
            if !files.is_empty() {
                send(
                    events,
                    OperationEvent::RescanFinalizing { total: files.len() },
                );
            }
            let mut summary = RescanSummary {
                added: report.additions().len(),
                updated: report.updates().len(),
                moved: report.moves().len(),
                deleted: report.deletions().len(),
                conflicts: report.conflicts().len(),
                failures: report.failures().len() + rejected.len(),
                sidecar_ignored,
                package_problems: sidecar
                    .as_ref()
                    .map_or(0, |sidecar| sidecar.package_problems(matched.len())),
            };
            for path in rejected {
                let reason = DomainError::InvalidRelativePath(path.clone()).to_string();
                send(events, OperationEvent::FileFailed { path, reason });
            }
            for (index, file) in files.iter().enumerate() {
                let path = file.path().as_str().to_owned();
                let plan_failure = failures.get(&path).cloned();
                let entry = matched.get(file.path());
                let mut applied = false;
                let failure = plan_failure.clone().or_else(|| {
                    let outcome = match entry {
                        // An entry applied before keeps its text: the note needs nothing.
                        Some(entry) if !to_apply.contains(file.path()) => finished(local, file)
                            .and_then(|done| {
                                if done {
                                    Ok(None)
                                } else {
                                    apply_sidecar_entry(local, catalog, file, entry)
                                        .map(|(_, failure)| failure)
                                }
                            }),
                        Some(entry) => apply_sidecar_entry(local, catalog, file, entry).map(
                            |(done, failure)| {
                                applied = done;
                                failure
                            },
                        ),
                        None if unchanged.contains(file.path()) => Ok(None),
                        None => apply_pdf_text_layer(local, catalog, file),
                    };
                    outcome.unwrap_or_else(|error| Some(error.to_string()))
                });
                // An unchanged file renders only when its cached thumbnail went missing.
                if let (Some(cache), Some(fingerprint)) = (thumbnails, file.fingerprint()) {
                    let key = fingerprint.sha256().to_string();
                    let rendered = match entry {
                        Some(_) => copy_sidecar_thumbnail(catalog, cache, file, &key),
                        None => {
                            cache.ensure(&key, |out| catalog.render_thumbnail(file.path(), out))
                        }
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
                        summary.failures += 1;
                    }
                    send(events, OperationEvent::FileFailed { path, reason });
                } else {
                    send(events, OperationEvent::FileSucceeded { path });
                }
                send(
                    events,
                    OperationEvent::Progress {
                        completed: index + 1,
                        total: files.len(),
                    },
                );
            }
            if let Some(cache) = thumbnails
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
            match project_rows(local, query, scope) {
                Ok(rows) => {
                    // Publish the whole-library count before `Completed`, which must stay the last
                    // event of a successful rescan.
                    send_indexed_count(local, events);
                    send(events, OperationEvent::LibraryLayout(layout));
                    OperationEvent::Completed {
                        summary,
                        query: query.to_owned(),
                        rows,
                    }
                }
                Err(error) => OperationEvent::Failed {
                    failure: (&error).into(),
                },
            }
        }
        Err(error) => OperationEvent::Failed {
            failure: (&error).into(),
        },
    };
    busy.store(false, Ordering::Release);
    send(events, last);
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

    #[test]
    fn the_controller_stays_send_and_sync() {
        fn assert_send_sync<T: Send + Sync>() {}
        assert_send_sync::<OperationController>();
    }
}
