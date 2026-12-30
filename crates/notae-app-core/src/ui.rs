//! UI state bridge and host-testable library/search view models.
//!
//! `library` and `search` project the shared index into rows the Android
//! surface can display, and compile on Linux for deterministic tests. The
//! `UiModel` keeps storage and application state synchronized; the UI
//! toolkit bindings and the Android event loop live in the app crates.
//!
//! [`state`]: crate::state

#![forbid(unsafe_code)]
pub mod browse;
pub mod library;
pub mod metadata_editor;
pub mod search;
pub mod viewer;

use std::collections::HashSet;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, PoisonError};

use notae_domain::Layout;

use crate::bar_notes::BarNotes;
use crate::clock::{unix_now, unix_now_ms};
use crate::data_files::DataFiles;
use crate::favorites::{Favorites, PieceRef};
use crate::operations::events::{OperationEvent, RescanSummary};
use crate::overlays::{Overlay, OverlayStore};
use crate::pdf_intent::ViewerError;
use crate::recent::RecentScores;
use crate::score_notes::ScoreNotes;
use crate::sets::{ItemKind, SetFieldError, SetFields, SetItem, SetStore};
use crate::state::{
    AppController, AppState, EventError, OperationState, RescanPhase, Transition, UiEvent,
};
use crate::storage::{LibraryRoot, StorageError, StorageState};
use crate::store_file::StoreFile;
use crate::sync::{Changed, SyncStores};
use crate::text::{Failure, SectionTitle, StatusMessage};
use crate::thumbnails::ThumbnailCache;
use crate::ui::browse::{
    ComposerCount, LibrarySection, Neighbours, SectionContext, SetEntry, composers, narrow_rows,
    neighbours, row_id, section_rows, sections_present, set_entries, sort_by_sections,
};
use crate::ui::metadata_editor::EditableMetadata;
use crate::ui::search::SearchRow;
use crate::ui_prefs::{
    LibraryView, OpenScoresIn, ScoreSort, SetsSort, UiPrefs, VersionChoice, ViewerLayout,
    ViewerPages, ViewerScale,
};

/// Where the model reports deletions the user makes, so sync can send them on as tombstones.
/// The default reports nowhere.
pub trait DeletionLog: Send + Sync {
    /// The item of `kind` with `natural_key` was deleted at `now_ms` (unix ms).
    fn deleted(&self, kind: notae_sync::Kind, natural_key: &str, now_ms: i64) {
        let _ = (kind, natural_key, now_ms);
    }
}

/// The log that reports nowhere, until sync sets its own.
struct NoDeletionLog;

impl DeletionLog for NoDeletionLog {}

/// What the app may present while a previously selected library is restored.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum StartupPresentation {
    /// The saved library permission has not been checked yet.
    Restoring,
    /// Storage is ready, but the first worker row projection has not arrived.
    LoadingRows,
    /// Setup, recovery, the library, or an actionable error may be presented.
    Ready,
}

/// A UI-facing snapshot of operation and library status.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct UiStatus {
    /// The background operation's state.
    pub operation: crate::state::OperationState,
    /// The last finished rescan's counts.
    pub latest_rescan: Option<RescanSummary>,
    /// Scores in the index.
    pub indexed_count: usize,
    /// Indexed PDFs with no extractable text; shown in Settings as a plain count.
    pub no_text_count: usize,
}

/// One set in the "Add to set…" checklist; `checked` when it holds the piece.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SetChoice {
    /// The set's id.
    pub id: String,
    /// The set's name.
    pub name: String,
    /// The set's ISO `YYYY-MM-DD` date, if it has one.
    pub date: Option<String>,
    /// How many items (pieces and notes) the set holds.
    pub count: usize,
    /// How many of them are pieces.
    pub pieces: usize,
    /// How many of them are text notes.
    pub notes: usize,
    /// Whether the set holds the piece the checklist is open for.
    pub checked: bool,
    /// Content keys of the set's first pieces, as on its card.
    pub preview_keys: Vec<String>,
}

/// Why a scan started by itself.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AutomaticScan {
    /// The user opened a library: a picked folder, a ZIP or a link.
    Opened,
    /// Notae started and opened the library it had before.
    Restored,
}

/// Where [`UiModel::move_set_item`] moves an item.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SetMove {
    /// By this many places; negative is up.
    By(i32),
    /// To this zero-based place.
    To(usize),
}

/// One score in the add picker.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct PickerRow {
    /// The score's content key.
    pub note_key: String,
    /// The score's title.
    pub title: String,
    /// The note number, when one is assigned.
    pub number: Option<String>,
    /// The composer or artist, when known.
    pub composer: Option<String>,
    /// In the set before the picker opened.
    pub in_set: bool,
    /// Added during this picker session.
    pub added: bool,
    /// The first-page PNG, once a scan has rendered it; filled in by the snapshot.
    pub thumbnail: Option<String>,
}

/// Bridge between the UI and the [`AppState`].
///
/// The glue is intentionally thin: it owns an [`AppController`]
/// (which holds the in-memory screen / library / search state) and a
/// [`StorageState`] (which holds the SAF-side root and source). The
/// [`StorageState`] is what the picker manipulates; the
/// [`AppController`] is what the rest of the UI dispatches against.
/// They are kept distinct so the storage layer can be swapped (host
/// test vs. device) without touching the state machine the UI
/// consumes.
pub struct UiModel {
    controller: AppController,
    storage: Arc<Mutex<StorageState>>,
    /// The open library's root, copied when storage became ready. The worker holds the
    /// [`LibrarySource`](crate::storage::LibrarySource) lock for a whole platform call, so the
    /// UI reads the root from here instead.
    ready_root: Option<LibraryRoot>,
    search_rows: Vec<SearchRow>,
    /// The rows are a search's hits, not the whole library: the worker's query is not blank.
    rows_filtered: bool,
    /// Content keys known to be in the library: the whole library's latest rows, and the hits of
    /// searches since.
    library_keys: HashSet<String>,
    indexed_count: usize,
    /// The layout of the open library, if it has one.
    library_layout: Option<Layout>,
    /// The language tag the system gives the app; empty until the app reports it. Not saved.
    system_language: String,
    latest_rescan: Option<RescanSummary>,
    /// Why the scan under way started by itself, so it confirms only a change; `None` when the
    /// user started it.
    automatic_scan: Option<AutomaticScan>,
    metadata_editor: Option<EditableMetadata>,
    metadata_error: Option<Failure>,
    pdf_launch_error: Option<ViewerError>,
    /// The score on Notae's viewer, while it is open.
    viewer: Option<viewer::ViewerState>,
    /// Drawings on set pieces; `None` until a data folder is set.
    overlays: Option<OverlayStore>,
    /// `(set id, item id)` of a piece with drawings waiting for "Remove" to be confirmed.
    pending_remove_item: Option<(String, String)>,
    section: LibrarySection,
    /// Recent's or Favorites' own section and composer filters, cleared when the view changes.
    view_filter: ViewFilter,
    /// Whether the window is under 600 dp wide, as the app last said; `None` until it does.
    compact_window: Option<bool>,
    recent: RecentScores,
    recent_file: Option<StoreFile>,
    favorites: Favorites,
    favorites_file: Option<StoreFile>,
    score_notes: ScoreNotes,
    score_notes_file: Option<StoreFile>,
    bar_notes: BarNotes,
    bar_notes_file: Option<StoreFile>,
    sets: SetStore,
    sets_file: Option<StoreFile>,
    /// The set whose deletion waits for the user's confirmation.
    pending_delete_set: Option<String>,
    /// The "Add to set…" checklist, while it is open.
    add_to_set: Option<AddToSet>,
    /// The piece that the set dialog, opened from the checklist's "New set", adds to the new set.
    new_set_piece: Option<String>,
    /// The add picker, while it is open over a set.
    add_picker: Option<AddPicker>,
    /// Reorder mode is on in the open set.
    reordering: bool,
    ui_prefs: UiPrefs,
    ui_prefs_file: Option<StoreFile>,
    /// The previewed row's selection id ([`row_id`]).
    selected: Option<String>,
    thumbnails: Option<ThumbnailCache>,
    startup_presentation: StartupPresentation,
    result_shown_at: Option<web_time::Instant>,
    /// The result warns about the library's package, so it stays until dismissed.
    result_warns: bool,
    /// Where the user's deletions go.
    deletion_log: Arc<dyn DeletionLog>,
}

/// How long a successful operation result stays in the banner before it clears itself.
pub const RESULT_VISIBLE_FOR: std::time::Duration = std::time::Duration::from_secs(5);

impl UiModel {
    /// Builds a `UiModel` around the supplied controller and storage
    /// state. Used by the Android entry point to share the storage
    /// state with the picker callback closures.
    #[must_use]
    pub fn from_parts(controller: AppController, storage: Arc<Mutex<StorageState>>) -> Self {
        Self {
            controller,
            storage,
            ready_root: None,
            search_rows: Vec::new(),
            rows_filtered: false,
            library_keys: HashSet::new(),
            indexed_count: 0,
            library_layout: None,
            system_language: String::new(),
            latest_rescan: None,
            automatic_scan: None,
            metadata_editor: None,
            metadata_error: None,
            pdf_launch_error: None,
            viewer: None,
            overlays: None,
            pending_remove_item: None,
            section: LibrarySection::All,
            view_filter: ViewFilter::default(),
            compact_window: None,
            recent: RecentScores::default(),
            recent_file: None,
            favorites: Favorites::default(),
            favorites_file: None,
            score_notes: ScoreNotes::default(),
            score_notes_file: None,
            bar_notes: BarNotes::default(),
            bar_notes_file: None,
            sets: SetStore::empty(),
            sets_file: None,
            pending_delete_set: None,
            add_to_set: None,
            new_set_piece: None,
            add_picker: None,
            reordering: false,
            ui_prefs: UiPrefs::default(),
            ui_prefs_file: None,
            selected: None,
            thumbnails: None,
            startup_presentation: StartupPresentation::Restoring,
            result_shown_at: None,
            result_warns: false,
            deletion_log: Arc::new(NoDeletionLog),
        }
    }

    /// Reports the user's deletions to `log` from now on.
    pub fn set_deletion_log(&mut self, log: Arc<dyn DeletionLog>) {
        self.deletion_log = log;
    }

    fn log_deleted(&self, kind: notae_sync::Kind, natural_key: &str) {
        self.deletion_log.deleted(kind, natural_key, unix_now_ms());
    }

    /// The stores, borrowed for one step of a sync round. Without a data folder there is no
    /// drawing store, so drawings neither sync nor apply.
    pub fn sync_stores(&mut self) -> SyncStores<'_> {
        SyncStores {
            favorites: &mut self.favorites,
            sets: &mut self.sets,
            notes: &mut self.score_notes,
            overlays: self.overlays.as_ref(),
            recent: &mut self.recent,
            prefs: &mut self.ui_prefs,
        }
    }

    /// Writes the stores a sync step `changed` (drawings were written as they were applied);
    /// `false` when any write failed. An open set that was deleted goes back to the list of sets.
    pub fn save_synced(&mut self, changed: Changed) -> bool {
        fn saved(result: std::io::Result<()>, what: &str) -> bool {
            result
                .inspect_err(|error| eprintln!("notae: cannot save synced {what}: {error}"))
                .is_ok()
        }
        let mut ok = true;
        if changed.contains(Changed::FAVORITES)
            && let Some(file) = &self.favorites_file
        {
            ok &= saved(self.favorites.save(file), "favorites");
        }
        if changed.contains(Changed::SETS)
            && let Some(file) = &self.sets_file
        {
            ok &= saved(self.sets.save(file), "sets");
        }
        if changed.contains(Changed::NOTES)
            && let Some(file) = &self.score_notes_file
        {
            ok &= saved(self.score_notes.save(file), "score notes");
        }
        if changed.contains(Changed::RECENT)
            && let Some(file) = &self.recent_file
        {
            ok &= saved(self.recent.save(file), "recent scores");
        }
        if changed.contains(Changed::PREFS) {
            ok &= saved(self.save_ui_prefs(), "settings");
        }
        if let LibrarySection::Set(id) = &self.section
            && self.sets.get(id).is_none()
        {
            log_prefs_error(self.select_section(LibrarySection::Sets));
        }
        ok
    }

    /// Builds a `UiModel` around a fresh `AppController` and an
    /// unconfigured storage state. The resulting state matches the
    /// `Setup::Unconfigured` / `Idle` contract the smoke test asserts
    /// on Linux.
    #[must_use]
    pub fn new() -> Self {
        Self::from_parts(
            AppController::new(),
            Arc::new(Mutex::new(StorageState::Unconfigured)),
        )
    }

    /// Returns a reference to the underlying [`AppController`]. Used by
    /// future tasks (Task 5 in particular) to plug the operation worker into
    /// the same state machine the UI is mutating.
    #[allow(dead_code)] // Touched by Task 5's worker integration.
    pub fn controller(&self) -> &AppController {
        &self.controller
    }

    /// Returns a mutable reference to the underlying [`AppController`].
    /// Same future use as [`UiModel::controller`].
    #[allow(dead_code)] // Touched by Task 5's worker integration.
    pub fn controller_mut(&mut self) -> &mut AppController {
        &mut self.controller
    }

    /// The current startup presentation gate.
    #[must_use]
    pub fn startup_presentation(&self) -> StartupPresentation {
        self.startup_presentation
    }

    /// Shows setup after the platform confirms there is no saved library root.
    pub fn finish_startup_without_library(&mut self) {
        if self.startup_presentation == StartupPresentation::Restoring {
            self.startup_presentation = StartupPresentation::Ready;
        }
    }

    /// Updates the storage state in place.
    ///
    /// A ready source is locked once here to copy its root; call this before the worker
    /// starts a scan over the source.
    pub fn set_storage(&mut self, state: StorageState) {
        if self.startup_presentation == StartupPresentation::Restoring {
            self.startup_presentation = if matches!(&state, StorageState::Ready(_)) {
                StartupPresentation::LoadingRows
            } else {
                StartupPresentation::Ready
            };
        }
        if matches!(
            self.controller.state().screen(),
            crate::state::Screen::Setup(_)
        ) && matches!(&state, StorageState::Ready(_))
        {
            // SAF readiness must also enable controller navigation. Scans are
            // started by the caller once the worker exists.
            self.controller.library_ready();
        }
        self.ready_root = match &state {
            StorageState::Ready(source) => Some(
                source
                    .lock()
                    .unwrap_or_else(PoisonError::into_inner)
                    .root()
                    .clone(),
            ),
            StorageState::Unconfigured
            | StorageState::PermissionLost(_)
            | StorageState::Error(_) => None,
        };
        // It goes with the library it came from; the new library's worker sends its own.
        self.set_library_layout(None);
        *self.storage.lock().unwrap_or_else(PoisonError::into_inner) = state;
    }

    /// Returns the persisted SAF tree URI for the active library.
    #[must_use]
    pub fn library_root_handle(&self) -> Option<String> {
        self.ready_root
            .as_ref()
            .map(|root| root.handle().to_owned())
    }

    /// Returns the latest PDF launch error, when a viewer could not be opened.
    #[must_use]
    pub fn pdf_launch_error(&self) -> Option<&ViewerError> {
        self.pdf_launch_error.as_ref()
    }

    /// Replaces the PDF launch error.
    pub fn set_pdf_launch_error(&mut self, error: Option<ViewerError>) {
        self.pdf_launch_error = error;
    }

    /// Replaces the rows currently displayed by the library screen and re-links saved pieces,
    /// as the row-carrying arms of [`Self::apply_operation_event`] do.
    ///
    /// Production rows arrive through [`Self::apply_operation_event`]; tests use this method
    /// to set up a library directly.
    pub fn set_search_rows(&mut self, rows: Vec<SearchRow>) {
        self.take_rows("", rows);
        self.forget_missing_selection();
        self.forget_missing_composer();
    }

    /// Returns the rows most recently projected by the operation worker.
    #[must_use]
    pub fn search_rows(&self) -> &[SearchRow] {
        &self.search_rows
    }

    /// The layout of the open library, if it has one.
    #[must_use]
    pub fn library_layout(&self) -> Option<&Layout> {
        self.library_layout.as_ref()
    }

    /// Whether [`UiModel::search_rows`] hold a search's hits instead of the whole library. This
    /// follows the worker's replies, so it stays true after Search closes until the whole
    /// library's rows come back.
    #[must_use]
    pub fn rows_filtered(&self) -> bool {
        self.rows_filtered
    }

    /// Content keys known to be in the library, also while [`UiModel::search_rows`] are a
    /// search's hits: the whole library's latest rows, and the hits since.
    #[must_use]
    pub fn library_keys(&self) -> &HashSet<String> {
        &self.library_keys
    }

    /// Takes rows the worker projected with `query` and re-links saved pieces to them.
    fn take_rows(&mut self, query: &str, rows: Vec<SearchRow>) {
        self.rows_filtered = !query.trim().is_empty();
        if !self.rows_filtered {
            self.library_keys.clear();
        }
        self.library_keys
            .extend(rows.iter().map(|row| row.note_key.clone()));
        self.search_rows = rows;
        self.order_rows();
        self.relink_saved_pieces();
    }

    /// Takes the library's layout; rows already here follow it at once.
    fn set_library_layout(&mut self, layout: Option<Layout>) {
        self.library_layout = layout;
        self.order_rows();
    }

    /// Puts the whole library's rows in its sections' order; a search's hits keep their own.
    fn order_rows(&mut self) {
        if !self.rows_filtered {
            sort_by_sections(&mut self.search_rows, self.library_layout.as_ref());
        }
    }

    /// Keeps every store, the drawings and the thumbnails in `files`, under their standard
    /// names (`recent.txt`, `favorites.json`, `score-notes.json`, `bar-notes.json`, `sets.json`,
    /// `ui-prefs.txt`, `overlays/`, `thumbnails/`), and loads the stores.
    pub fn set_data_files(&mut self, files: Arc<dyn DataFiles>) {
        let file = |name: &str| StoreFile::new(Arc::clone(&files), name);
        self.set_recent_file(file("recent.txt"));
        self.set_favorites_file(file("favorites.json"));
        self.set_score_notes_file(file("score-notes.json"));
        let bar_notes = file("bar-notes.json");
        self.bar_notes = BarNotes::load(&bar_notes);
        self.bar_notes_file = Some(bar_notes);
        // Before the UI preferences, which reopen a saved set only if it still exists.
        self.set_sets_file(file("sets.json"));
        self.overlays = Some(OverlayStore::new(Arc::clone(&files)));
        self.set_ui_prefs_file(file("ui-prefs.txt"));
        self.thumbnails = Some(ThumbnailCache::new(files));
    }

    fn set_recent_file(&mut self, file: StoreFile) {
        self.recent = RecentScores::load(&file);
        self.recent_file = Some(file);
    }

    fn set_favorites_file(&mut self, file: StoreFile) {
        self.favorites = Favorites::load(&file);
        self.favorites_file = Some(file);
    }

    /// Loads the recent list from, and later saves it to, the file at `path`.
    pub fn set_recent_path(&mut self, path: PathBuf) {
        if let Some(file) = fs_store_file(&path) {
            self.set_recent_file(file);
        }
    }

    /// Loads the favorites from, and later saves them to, the file at `path`.
    pub fn set_favorites_path(&mut self, path: PathBuf) {
        if let Some(file) = fs_store_file(&path) {
            self.set_favorites_file(file);
        }
    }

    /// Stars or unstars the score with `note_key`; returns whether it is now a favorite.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the file cannot be saved; the in-memory list is still updated.
    /// A key that is not in the library changes nothing and returns `Ok(false)`.
    pub fn toggle_favorite(&mut self, note_key: &str) -> std::io::Result<bool> {
        let Some(path) = self
            .search_rows
            .iter()
            .find(|row| row.note_key == note_key)
            .map(|row| row.relative_path.clone())
        else {
            return Ok(false);
        };
        let now = self.favorites.toggle(
            PieceRef {
                key: note_key.to_owned(),
                path,
            },
            unix_now_ms(),
        );
        if !now {
            self.log_deleted(notae_sync::Kind::Favorite, note_key);
        }
        if let Some(file) = &self.favorites_file {
            self.favorites.save(file)?;
        }
        Ok(now)
    }

    fn set_score_notes_file(&mut self, file: StoreFile) {
        self.score_notes = ScoreNotes::load(&file);
        self.score_notes_file = Some(file);
    }

    /// Loads the score notes from, and later saves them to, the file at `path`.
    pub fn set_score_notes_path(&mut self, path: PathBuf) {
        if let Some(file) = fs_store_file(&path) {
            self.set_score_notes_file(file);
        }
    }

    /// The score note of the score with `key`.
    #[must_use]
    pub fn score_note(&self, key: &str) -> Option<&str> {
        self.score_notes.get(key)
    }

    /// Every score note.
    #[must_use]
    pub fn score_notes(&self) -> &ScoreNotes {
        &self.score_notes
    }

    /// Stores the score note of the score with `key`; blank text clears it. A key that is not
    /// in the library changes nothing.
    pub fn set_score_note(&mut self, key: &str, text: &str) {
        let Some(path) = self
            .search_rows
            .iter()
            .find(|row| row.note_key == key)
            .map(|row| row.relative_path.clone())
        else {
            return;
        };
        let piece = PieceRef {
            key: key.to_owned(),
            path,
        };
        let had_note = self.score_notes.get(key).is_some();
        if self.score_notes.set(piece, text, unix_now_ms()) {
            if had_note && self.score_notes.get(key).is_none() {
                self.log_deleted(notae_sync::Kind::ScoreNote, key);
            }
            self.save_score_notes();
        }
    }

    fn save_score_notes(&self) {
        if let Some(file) = &self.score_notes_file
            && let Err(error) = self.score_notes.save(file)
        {
            eprintln!("notae: cannot save score notes: {error}");
        }
    }

    /// Every bar note.
    #[must_use]
    pub fn bar_notes(&self) -> &BarNotes {
        &self.bar_notes
    }

    /// Stores the note on `bar` of the score with `key`; blank text removes it. A key that is
    /// not in the library changes nothing.
    pub fn set_bar_note(&mut self, key: &str, bar: u32, text: &str) {
        let Some(path) = self
            .search_rows
            .iter()
            .find(|row| row.note_key == key)
            .map(|row| row.relative_path.clone())
        else {
            return;
        };
        let piece = PieceRef {
            key: key.to_owned(),
            path,
        };
        if self.bar_notes.set(piece, bar, text, unix_now_ms()) {
            self.save_bar_notes();
        }
    }

    /// Removes the note on `bar` of the score with `key`.
    pub fn remove_bar_note(&mut self, key: &str, bar: u32) {
        if self.bar_notes.remove(key, bar) {
            self.save_bar_notes();
        }
    }

    fn save_bar_notes(&self) {
        if let Some(file) = &self.bar_notes_file
            && let Err(error) = self.bar_notes.save(file)
        {
            eprintln!("notae: cannot save bar notes: {error}");
        }
    }

    /// Whether the score with `key` is starred.
    #[must_use]
    pub fn is_favorite(&self, key: &str) -> bool {
        self.favorites.contains(key)
    }

    /// The starred scores, newest first.
    #[must_use]
    pub fn favorites(&self) -> &[PieceRef] {
        self.favorites.items()
    }

    /// The drawings on set pieces.
    #[must_use]
    pub const fn overlays(&self) -> Option<&OverlayStore> {
        self.overlays.as_ref()
    }

    /// Saves the drawings on set item `item_id`, which makes it "In this set only"; an empty
    /// overlay keeps it so, with no marks.
    pub fn save_overlay(&mut self, set_id: &str, item_id: &str, overlay: &Overlay) {
        if self
            .sets
            .get(set_id)
            .is_none_or(|set| set.items.iter().all(|item| item.id != item_id))
        {
            eprintln!("notae: drawings for a set item that no longer exists are dropped");
            return;
        }
        let Some(store) = &self.overlays else {
            return;
        };
        let stamped = Overlay {
            modified: unix_now_ms(),
            ..overlay.clone()
        };
        if let Err(error) = store.put(set_id, item_id, &stamped) {
            eprintln!("notae: cannot save drawings: {error}");
        }
    }

    /// Saves the marks on the score with content key `key`; an empty overlay deletes them. A key
    /// that is not in the library changes nothing.
    pub fn save_score_overlay(&mut self, key: &str, overlay: &Overlay) {
        let Some(path) = self
            .search_rows
            .iter()
            .find(|row| row.note_key == key)
            .map(|row| row.relative_path.clone())
        else {
            eprintln!("notae: marks for a score not in the library are dropped");
            return;
        };
        let Some(store) = &self.overlays else {
            return;
        };
        let erased = overlay.is_empty() && store.get_score(key).is_some();
        let stamped = Overlay {
            modified: unix_now_ms(),
            ..overlay.clone()
        };
        match store.put_score(key, &path, &stamped) {
            Ok(()) if erased => self.log_deleted(
                notae_sync::Kind::Drawing,
                &format!("{}{key}", crate::sync::SCORE_DRAWING_PREFIX),
            ),
            Ok(()) => {}
            Err(error) => eprintln!("notae: cannot save the score's marks: {error}"),
        }
    }

    /// "In this set only" on set item `item_id`: on, the item gets its own copy of its score's
    /// marks (none yet when the score has none, and the item stays set-only); off, the item's
    /// own marks are deleted, so the score's show again.
    pub fn set_overlay_set_only(&mut self, set_id: &str, item_id: &str, set_only: bool) {
        let Some(key) = self.sets.get(set_id).and_then(|set| {
            set.items.iter().find_map(|item| match &item.kind {
                crate::sets::ItemKind::Piece(piece) if item.id == item_id => {
                    Some(piece.key.clone())
                }
                _ => None,
            })
        }) else {
            return;
        };
        let Some(store) = &self.overlays else {
            return;
        };
        if !set_only {
            if store.has_file(set_id, item_id) {
                store.remove_item(set_id, item_id);
                self.log_deleted(notae_sync::Kind::Drawing, &format!("{set_id}/{item_id}"));
            }
        } else if !store.has_file(set_id, item_id) {
            let marks = store.get_score(&key).unwrap_or(Overlay {
                content_key: key,
                pages: Vec::new(),
                modified: 0,
            });
            self.save_overlay(set_id, item_id, &marks);
        }
    }

    /// The drawings the viewer shows on `row`, its score or one near it, and whether they are the set item's own ("In this set
    /// only"): the item's own, else its score's; outside a set, the score's. An item file that
    /// cannot be read shows nothing and stays set-only, so a save never goes to the score.
    #[must_use]
    pub fn viewer_overlay(&self, row: &SearchRow) -> (Option<Overlay>, bool) {
        let Some(store) = self.overlays.as_ref() else {
            return (None, false);
        };
        if let (Some(set_id), Some(item_id)) = (self.viewer_set_id(), row.item_id.as_deref()) {
            if let Some(own) = store.get(set_id, item_id) {
                return (Some(own), true);
            }
            if store.has_file(set_id, item_id) {
                eprintln!("notae: cannot read the drawings on set item {set_id}/{item_id}");
                return (None, true);
            }
        }
        (store.get_score(&row.note_key), false)
    }

    /// Removes an item from a set, with its drawings.
    fn remove_item_with_drawings(&mut self, set_id: &str, item_id: &str, now: u64) -> bool {
        let removed = self.sets.remove_item(set_id, item_id, now);
        if removed && let Some(store) = &self.overlays {
            let drawn = store.has_file(set_id, item_id);
            store.remove_item(set_id, item_id);
            if drawn {
                self.log_deleted(notae_sync::Kind::Drawing, &format!("{set_id}/{item_id}"));
            }
        }
        removed
    }

    fn set_sets_file(&mut self, file: StoreFile) {
        self.sets = SetStore::load(&file);
        self.sets_file = Some(file);
    }

    /// Loads the singing sets from, and later saves them to, the file at `path`. Call before
    /// [`UiModel::set_ui_prefs_path`], which checks a saved open set against them.
    pub fn set_sets_path(&mut self, path: PathBuf) {
        if let Some(file) = fs_store_file(&path) {
            self.set_sets_file(file);
        }
    }

    /// The singing sets.
    #[must_use]
    pub fn sets(&self) -> &SetStore {
        &self.sets
    }

    /// The suggested file name and the text of the export (favorites, sets, score notes,
    /// drawings, bar notes) made at `now`.
    #[must_use]
    pub fn export_sets(&self, now: u64) -> (String, String) {
        (
            crate::backup::suggested_file_name(now),
            crate::backup::export_json(
                &self.favorites,
                &self.sets,
                &self.score_notes,
                &self.all_overlays(),
                &self
                    .overlays
                    .as_ref()
                    .map(OverlayStore::all_scores)
                    .unwrap_or_default(),
                &self.bar_notes,
            ),
        )
    }

    /// Adds the backup's sets beside the current ones, replacing those with the same id, merges
    /// its favorites, and saves both files. Pieces are re-linked against the open library.
    pub fn import_backup(&mut self, backup: crate::backup::Backup) {
        for set in &backup.sets {
            let from_file = backup
                .overlays
                .iter()
                .filter(|drawn| drawn.set_id == set.id)
                .map(|drawn| (drawn.item_id.clone(), drawn.overlay.clone()))
                .collect();
            self.replace_overlays(set, from_file);
        }
        if let Some(store) = &self.overlays {
            for marks in &backup.score_overlays {
                let local = store.get_score(&marks.key).map(|local| local.modified);
                if local.is_none_or(|local| local <= marks.overlay.modified)
                    && let Err(error) = store.put_score(&marks.key, &marks.path, &marks.overlay)
                {
                    eprintln!("notae: cannot save imported marks: {error}");
                }
            }
        }
        crate::backup::apply_import(
            &mut self.favorites,
            &mut self.sets,
            &mut self.score_notes,
            &mut self.bar_notes,
            backup,
        );
        if let Some(file) = &self.favorites_file
            && let Err(error) = self.favorites.save(file)
        {
            eprintln!("notae: cannot save favorites: {error}");
        }
        self.save_sets();
        self.save_score_notes();
        self.save_bar_notes();
        self.relink_saved_pieces();
    }

    /// The drawings each piece of set `set_id` shows, as `(item id, overlay)`: its own, else its
    /// score's; what a shared set carries.
    #[must_use]
    pub fn shown_set_overlays(&self, set_id: &str) -> Vec<(String, Overlay)> {
        self.overlays
            .as_ref()
            .zip(self.sets.get(set_id))
            .map(|(store, set)| crate::share::shown_overlays(set, store))
            .unwrap_or_default()
    }

    /// Whether any piece of set `set_id` shows drawings: its own or its score's.
    #[must_use]
    pub fn set_has_drawings(&self, set_id: &str) -> bool {
        let Some(store) = &self.overlays else {
            return false;
        };
        store.has_any(set_id)
            || self.sets.get(set_id).is_some_and(|set| {
                set.items.iter().any(|item| match &item.kind {
                    crate::sets::ItemKind::Piece(piece) => store.has_score(&piece.key),
                    crate::sets::ItemKind::Note { .. } => false,
                })
            })
    }

    /// Every drawing in every set, for the export.
    fn all_overlays(&self) -> Vec<crate::backup::ItemOverlay> {
        let Some(store) = &self.overlays else {
            return Vec::new();
        };
        self.sets
            .sets()
            .iter()
            .flat_map(|set| {
                store
                    .all_for(&set.id)
                    .into_iter()
                    .map(|(item_id, overlay)| crate::backup::ItemOverlay {
                        set_id: set.id.clone(),
                        item_id,
                        overlay,
                    })
            })
            .collect()
    }

    /// Before `set` replaces (or joins as) the set with its id: each of its items takes the file's drawings,
    /// else the drawings of the local piece it pairs with ([`crate::share::pair_items`]); every other drawing in
    /// the set is removed.
    fn replace_overlays(&self, set: &crate::sets::Set, from_file: Vec<(String, Overlay)>) {
        let Some(store) = &self.overlays else {
            return;
        };
        let mut kept: Vec<(String, Overlay)> = from_file
            .into_iter()
            .filter(|(item_id, _)| set.items.iter().any(|item| &item.id == item_id))
            .collect();
        if let Some(local) = self.sets.get(&set.id) {
            for (id, local_id) in crate::share::pair_items(set, local) {
                if kept.iter().all(|(item_id, _)| *item_id != id)
                    && let Some(overlay) = store.get(&set.id, &local_id)
                {
                    kept.push((id, overlay));
                }
            }
        }
        store.remove_set(&set.id);
        for (item_id, overlay) in kept {
            if let Err(error) = store.put(&set.id, &item_id, &overlay) {
                eprintln!("notae: cannot save imported drawings: {error}");
            }
        }
    }

    /// Adds a shared set with its pieces matched against the library now, then saves and relinks.
    /// Call it while the rows are the whole library ([`UiModel::rows_filtered`] is false).
    /// With `keep_both` it goes beside the set with its id ([`crate::share::keep_both`]); otherwise
    /// it replaces that set, keeping its set notes the file lacks ([`crate::share::keep_set_notes`]).
    /// Its edited time is now, so it sorts first among the sets.
    pub fn import_shared_set(&mut self, shared: &crate::share::SharedSet, keep_both: bool) {
        let mut set = crate::share::match_pieces(shared, &self.search_rows).set;
        set.modified = unix_now();
        set.modified_ms = unix_now_ms();
        let set = if keep_both {
            crate::share::keep_both(set, &self.sets)
        } else {
            if let Some(local) = self.sets.get(&set.id) {
                crate::share::keep_set_notes(&mut set, local);
            }
            set
        };
        self.replace_overlays(&set, shared.overlays.clone());
        self.sets.put(set);
        self.save_sets();
        self.relink_saved_pieces();
    }

    /// Remembers `item_id` as the open set's item last opened ("Just opened") and saves the
    /// set; its edited time does not change. Outside a set nothing happens.
    pub fn mark_set_item_opened(&mut self, item_id: &str) {
        let LibrarySection::Set(set_id) = &self.section else {
            return;
        };
        if self.sets.mark_opened(set_id, item_id) {
            self.save_sets();
        }
    }

    /// The open set's item last opened; `None` outside a set.
    #[must_use]
    pub fn just_opened_item(&self) -> Option<&str> {
        let LibrarySection::Set(set_id) = &self.section else {
            return None;
        };
        self.sets.get(set_id)?.last_opened_item.as_deref()
    }

    /// Opens the viewer on the score `note_key`, or on set item `item_id` of the open set, and
    /// counts it as opened. `false` when the score is not on display.
    pub fn open_viewer(&mut self, note_key: &str, item_id: Option<&str>) -> bool {
        let set_id = match (&self.section, item_id) {
            (LibrarySection::Set(set_id), Some(_)) => Some(set_id.clone()),
            _ => None,
        };
        let row = match item_id {
            Some(item_id) => self.set_entry_row(item_id),
            None => self
                .search_rows
                .iter()
                .find(|row| row.note_key == note_key)
                .cloned(),
        };
        let Some(row) = row.filter(|row| !row.missing) else {
            return false;
        };
        self.show_in_viewer(row, set_id);
        true
    }

    fn show_in_viewer(&mut self, row: SearchRow, set_id: Option<String>) {
        if let Some(item_id) = &row.item_id {
            self.mark_set_item_opened(item_id);
        }
        if let Err(error) = self.record_opened(&row.note_key) {
            eprintln!("notae: cannot save recent scores: {error}");
        }
        self.viewer = Some(viewer::ViewerState { row, set_id });
    }

    /// The open set's piece `item_id`, as the set shows it.
    fn set_entry_row(&self, item_id: &str) -> Option<SearchRow> {
        self.open_set_entries()
            .into_iter()
            .find_map(|entry| match entry {
                SetEntry::Piece(row) if row.item_id.as_deref() == Some(item_id) => Some(row),
                _ => None,
            })
    }

    fn open_set_entries(&self) -> Vec<SetEntry> {
        let LibrarySection::Set(set_id) = &self.section else {
            return Vec::new();
        };
        self.sets
            .get(set_id)
            .map(|set| set_entries(&self.search_rows, set))
            .unwrap_or_default()
    }

    /// The viewer's score, refreshed from the library and its set.
    #[must_use]
    pub fn viewer_row(&self) -> Option<SearchRow> {
        let state = self.viewer.as_ref()?;
        let fresh = match &state.row.item_id {
            Some(item_id) => self.set_entry_row(item_id),
            None => self
                .search_rows
                .iter()
                .find(|row| row.note_key == state.row.note_key)
                .cloned(),
        };
        Some(fresh.unwrap_or_else(|| state.row.clone()))
    }

    /// The set the viewer's score was opened from.
    #[must_use]
    pub fn viewer_set_id(&self) -> Option<&str> {
        self.viewer.as_ref()?.set_id.as_deref()
    }

    /// Where the viewer's set item stands among its set's pieces; `None` outside a set.
    #[must_use]
    pub fn viewer_place(&self) -> Option<viewer::SetPlace> {
        let item_id = self.viewer.as_ref()?.row.item_id.clone()?;
        viewer::place(&self.open_set_entries(), &item_id)
    }

    /// The pieces of the set around the viewer's, itself included, [`viewer::NEAR`] each way, in
    /// the set's order; empty outside a set.
    #[must_use]
    pub fn viewer_near(&self) -> Vec<(SearchRow, viewer::SetPlace)> {
        let Some(item_id) = self
            .viewer
            .as_ref()
            .and_then(|state| state.row.item_id.as_deref())
        else {
            return Vec::new();
        };
        viewer::near(&self.open_set_entries(), item_id)
    }

    /// The viewer scrolled to the set's piece `item_id`; one not in its set changes nothing.
    pub fn viewer_show(&mut self, item_id: &str) {
        let Some(state) = &self.viewer else {
            return;
        };
        if state.set_id.is_none() || state.row.item_id.as_deref() == Some(item_id) {
            return;
        }
        let Some(row) = self.set_entry_row(item_id).filter(|row| !row.missing) else {
            return;
        };
        let set_id = self.viewer_set_id().map(str::to_owned);
        self.show_in_viewer(row, set_id);
    }

    /// Previous or Next piece: replaces the viewer's score, so Back still closes the viewer.
    pub fn viewer_step(&mut self, forward: bool) {
        let Some(place) = self.viewer_place() else {
            return;
        };
        let Some(row) = (if forward { place.next } else { place.previous }) else {
            return;
        };
        let set_id = self.viewer_set_id().map(str::to_owned);
        self.show_in_viewer(row, set_id);
    }

    /// Closes the viewer; `false` when it was not open.
    pub fn close_viewer(&mut self) -> bool {
        self.viewer.take().is_some()
    }

    /// Whether the "Scores now open in Notae" hint is due.
    #[must_use]
    pub fn viewer_hint_due(&self) -> bool {
        !self.ui_prefs.viewer_hint_shown
    }

    /// The hint was dismissed or seen; it never shows again.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the preferences cannot be saved.
    pub fn viewer_hint_seen(&mut self) -> std::io::Result<()> {
        if self.ui_prefs.viewer_hint_shown {
            return Ok(());
        }
        self.ui_prefs.viewer_hint_shown = true;
        self.save_ui_prefs()
    }

    /// Validates `fields`, adds the set and opens it. A set made from the "Add to set…"
    /// checklist's "New set" gets that piece instead, and the owner stays where they were.
    ///
    /// # Errors
    ///
    /// The validation error; nothing is created. A failed save is logged and the set stays in
    /// memory.
    pub fn create_set(&mut self, fields: SetFields) -> Result<String, SetFieldError> {
        let fields = fields.validate()?;
        let now = unix_now();
        let id = self.sets.create(fields, now);
        match self
            .new_set_piece
            .take()
            .and_then(|key| self.piece_ref(&key))
        {
            Some(piece) => {
                self.sets.add_piece(&id, piece, now);
                self.save_sets();
            }
            None => {
                self.save_sets();
                log_prefs_error(self.select_section(LibrarySection::Set(id.clone())));
            }
        }
        Ok(id)
    }

    /// The set dialog was closed without saving; a piece waiting for a new set is forgotten.
    pub fn set_dialog_cancelled(&mut self) {
        self.new_set_piece = None;
    }

    /// A library piece as a set or favorite reference, if `key` is in the library.
    fn piece_ref(&self, key: &str) -> Option<PieceRef> {
        let picker_rows = self
            .add_picker
            .iter()
            .flat_map(|picker| picker.rows.iter().flatten());
        picker_rows
            .chain(&self.search_rows)
            .find(|row| row.note_key == key)
            .map(|row| PieceRef {
                key: key.to_owned(),
                path: row.relative_path.clone(),
            })
    }

    /// Opens the "Add to set…" checklist for the library piece `key`.
    pub fn add_to_set_requested(&mut self, key: &str) {
        if self.piece_ref(key).is_none() {
            return;
        }
        self.add_to_set = Some(AddToSet {
            key: key.to_owned(),
            order: self
                .sets
                .sets_by_modified()
                .into_iter()
                .map(|set| set.id.clone())
                .collect(),
        });
    }

    /// The note key the checklist is open for.
    #[must_use]
    pub fn add_to_set_key(&self) -> Option<&str> {
        self.add_to_set.as_ref().map(|open| open.key.as_str())
    }

    /// The title of the piece the checklist is open for.
    #[must_use]
    pub fn add_to_set_title(&self) -> String {
        self.add_to_set_key()
            .and_then(|key| self.search_rows.iter().find(|row| row.note_key == key))
            .map_or_else(String::new, |row| row.title.clone())
    }

    /// The checklist's rows: every set, most recently edited first when the checklist opened,
    /// checked when it holds the piece.
    #[must_use]
    pub fn add_to_set_choices(&self) -> Vec<SetChoice> {
        let Some(open) = &self.add_to_set else {
            return Vec::new();
        };
        let containing = self.sets.sets_containing(&open.key);
        let cards = crate::ui::browse::set_cards(&self.sets, SetsSort::Edited, &[], unix_now());
        open.order
            .iter()
            .filter_map(|id| cards.iter().find(|card| card.id == id.as_str()))
            .map(|card| SetChoice {
                id: card.id.clone(),
                name: card.name.clone(),
                date: card.date.clone(),
                count: card.count,
                pieces: card.pieces,
                notes: card.notes,
                checked: containing.iter().any(|id| card.id == id.as_str()),
                preview_keys: card.preview_keys.clone(),
            })
            .collect()
    }

    /// Checks or unchecks a set in the checklist: checking appends the piece; unchecking removes
    /// the last item with that key from the set.
    pub fn set_membership_toggled(&mut self, set_id: &str, key: &str) {
        let now = unix_now();
        let last_copy = self.sets.get(set_id).and_then(|set| {
            set.items
                .iter()
                .rev()
                .find(|item| matches!(&item.kind, ItemKind::Piece(piece) if piece.key == key))
                .map(|item| item.id.clone())
        });
        if let Some(item_id) = &last_copy
            && self.ask_before_removing(set_id, item_id)
        {
            return;
        }
        let changed = match last_copy {
            Some(item_id) => self.remove_item_with_drawings(set_id, &item_id, now),
            None => self
                .piece_ref(key)
                .and_then(|piece| self.sets.add_piece(set_id, piece, now))
                .is_some(),
        };
        if changed {
            self.save_sets();
            self.forget_missing_selection();
        }
    }

    /// Closes the checklist.
    pub fn add_to_set_closed(&mut self) {
        self.add_to_set = None;
    }

    /// The checklist's "New set": closes it and keeps its piece for the set dialog's save.
    pub fn add_to_set_new_set_requested(&mut self) {
        self.new_set_piece = self.add_to_set.take().map(|open| open.key);
    }

    /// Removes one item from the open set; a piece with drawings waits for
    /// [`Self::confirm_remove_item`].
    pub fn remove_set_item_requested(&mut self, item_id: &str) {
        let LibrarySection::Set(set_id) = &self.section else {
            return;
        };
        let set_id = set_id.clone();
        if !self.ask_before_removing(&set_id, item_id) {
            self.remove_and_save(&set_id, item_id);
        }
    }

    fn remove_and_save(&mut self, set_id: &str, item_id: &str) {
        if self.remove_item_with_drawings(set_id, item_id, unix_now()) {
            self.save_sets();
            self.forget_missing_selection();
        }
    }

    /// Holds the removal of an item with drawings for confirmation; `false` when it has none.
    fn ask_before_removing(&mut self, set_id: &str, item_id: &str) -> bool {
        let drawn = self.overlays.as_ref().is_some_and(|store| {
            store
                .get(set_id, item_id)
                .is_some_and(|overlay| !overlay.is_empty())
        });
        if drawn {
            self.pending_remove_item = Some((set_id.to_owned(), item_id.to_owned()));
        }
        drawn
    }

    /// The piece waiting for "Remove" to be confirmed: its item id and title.
    #[must_use]
    pub fn pending_remove_item(&self) -> Option<(String, String)> {
        let (set_id, item_id) = self.pending_remove_item.as_ref()?;
        let set = self.sets.get(set_id)?;
        let item = set.items.iter().find(|item| &item.id == item_id)?;
        let ItemKind::Piece(piece) = &item.kind else {
            return None;
        };
        let title = self
            .search_rows
            .iter()
            .find(|row| row.note_key == piece.key)
            .map(|row| row.title.clone())
            .or_else(|| item.title.clone())
            .unwrap_or_else(|| crate::share::file_stem(&piece.path));
        Some((item_id.clone(), title))
    }

    /// Removes the piece the user was asked about, with its drawings.
    pub fn confirm_remove_item(&mut self) {
        if let Some((set_id, item_id)) = self.pending_remove_item.take() {
            self.remove_and_save(&set_id, &item_id);
        }
    }

    /// Keeps the piece the user was asked about; `false` when nothing was asked.
    pub fn cancel_remove_item(&mut self) -> bool {
        self.pending_remove_item.take().is_some()
    }

    /// Starts reorder mode in the open set and closes the details beside it. Outside a set,
    /// or on the search screen, nothing happens.
    pub fn reorder_started(&mut self) {
        if matches!(self.section, LibrarySection::Set(_))
            && matches!(self.state().screen(), crate::state::Screen::Library)
        {
            self.reordering = true;
            self.select_note(None);
        }
    }

    /// Ends reorder mode; the layout was never changed, so the owner's choice shows again.
    pub fn reorder_finished(&mut self) {
        self.reordering = false;
    }

    /// Reorder mode is on in the open set.
    #[must_use]
    pub fn reordering(&self) -> bool {
        self.reordering
    }

    /// Moves an item of the open set by `delta` places (up and down) or to `index` (a drag),
    /// clamped to the set, and saves the set.
    pub fn move_set_item(&mut self, item_id: &str, to: SetMove) {
        let LibrarySection::Set(set_id) = &self.section else {
            return;
        };
        let now = unix_now();
        let moved = match to {
            SetMove::By(delta) => self.sets.move_item(set_id, item_id, delta, now),
            SetMove::To(index) => self.sets.move_item_to(set_id, item_id, index, now),
        };
        if moved {
            self.save_sets();
        }
    }

    /// Reorders the set's items once by `by` and saves the set. By number: numbered pieces
    /// ascending, then unnumbered ones by title; by title: ignoring case, in Polish alphabet
    /// order. Pieces no longer in the library and text notes follow, in the order they had. An
    /// unknown set, or rows that are a search's hits, do nothing.
    pub fn sort_set(&mut self, set_id: &str, by: ScoreSort) {
        // A search's hits lack the other pieces' numbers and titles, which would scramble the
        // set; Search covers the set, so this is only the moment before the library's rows return.
        if self.rows_filtered {
            return;
        }
        let rows = &self.search_rows;
        let key = |item: &SetItem| {
            let row = match &item.kind {
                ItemKind::Piece(piece) => rows.iter().find(|row| row.note_key == piece.key),
                ItemKind::Note { .. } => None,
            };
            // Items without a library row go last and tie, so they keep their order.
            row.map_or((true, None), |row| {
                let number = match by {
                    ScoreSort::Number => row.id.as_deref().and_then(|id| id.parse::<u32>().ok()),
                    ScoreSort::Title => None,
                };
                (
                    false,
                    Some((
                        number.is_none(),
                        number,
                        crate::ui::browse::title_key(&row.title),
                    )),
                )
            })
        };
        if self.sets.sort_items(set_id, unix_now(), key) {
            self.save_sets();
        }
    }

    /// Appends each library score of `keys` that the set does not hold yet, in the given order,
    /// and saves the set. Keys not in the library and an unknown set are skipped.
    pub fn add_scores_to_set(&mut self, set_id: &str, keys: &[String]) {
        let now = unix_now();
        let mut added = false;
        for key in keys {
            let held = self.sets.sets_containing(key).iter().any(|id| id == set_id);
            if held {
                continue;
            }
            if let Some(piece) = self.piece_ref(key) {
                added |= self.sets.add_piece(set_id, piece, now).is_some();
            }
        }
        if added {
            self.save_sets();
        }
    }

    /// The library paths of the scores of `keys`, in the given order; keys not in the library
    /// are skipped.
    #[must_use]
    pub fn score_paths(&self, keys: &[String]) -> Vec<String> {
        keys.iter()
            .filter_map(|key| self.piece_ref(key))
            .map(|piece| piece.path)
            .collect()
    }

    /// Appends a text note to the open set and closes the add picker. Blank text does nothing.
    pub fn add_note_requested(&mut self, text: &str) {
        let LibrarySection::Set(set_id) = &self.section else {
            return;
        };
        let text = text.trim();
        if text.is_empty() {
            return;
        }
        if self
            .sets
            .add_note(set_id, text.to_owned(), unix_now())
            .is_some()
        {
            self.save_sets();
            self.add_picker = None;
        }
    }

    /// Replaces a note's text in the open set. Blank text does nothing.
    pub fn edit_note_requested(&mut self, item_id: &str, text: &str) {
        let LibrarySection::Set(set_id) = &self.section else {
            return;
        };
        let text = text.trim();
        if !text.is_empty()
            && self
                .sets
                .edit_note(set_id, item_id, text.to_owned(), unix_now())
        {
            self.save_sets();
        }
    }

    /// Stores the set note on a piece of the open set; blank text clears it.
    pub fn save_set_note(&mut self, item_id: &str, text: &str) {
        let LibrarySection::Set(set_id) = &self.section else {
            return;
        };
        if self.sets.edit_set_note(set_id, item_id, text, unix_now()) {
            self.save_sets();
        }
    }

    /// Opens the add picker over the open set.
    pub fn add_picker_opened(&mut self) {
        let LibrarySection::Set(set_id) = &self.section else {
            return;
        };
        let Some(set) = self.sets.get(set_id) else {
            return;
        };
        let before = set
            .items
            .iter()
            .filter_map(|item| match &item.kind {
                ItemKind::Piece(piece) => Some(piece.key.clone()),
                ItemKind::Note { .. } => None,
            })
            .collect();
        self.add_picker = Some(AddPicker {
            set_id: set.id.clone(),
            before,
            added: Vec::new(),
            query: String::new(),
            rows: None,
        });
    }

    /// Whether the add picker is open.
    #[must_use]
    pub fn add_picker_open(&self) -> bool {
        self.add_picker.is_some()
    }

    /// The picker's search text. A blank query lists the whole library at once; any other waits
    /// for the worker's [`OperationEvent::PickerRows`].
    pub fn add_picker_search_changed(&mut self, query: &str) {
        if let Some(picker) = &mut self.add_picker {
            picker.query = query.to_owned();
            if query.trim().is_empty() {
                picker.rows = None;
            }
        }
    }

    /// Taps a picker row: adds the piece at the end of the set, or, if this session added it,
    /// removes the copy this session added last.
    pub fn add_picker_toggled(&mut self, key: &str) {
        let now = unix_now();
        let piece = self.piece_ref(key);
        let Some(picker) = &mut self.add_picker else {
            return;
        };
        let changed = match picker.added.iter().rposition(|(added, _)| added == key) {
            Some(index) => {
                let (_, item_id) = picker.added.remove(index);
                let set_id = picker.set_id.clone();
                self.remove_item_with_drawings(&set_id, &item_id, now)
            }
            None => match piece.and_then(|piece| self.sets.add_piece(&picker.set_id, piece, now)) {
                Some(item_id) => {
                    picker.added.push((key.to_owned(), item_id));
                    true
                }
                None => false,
            },
        };
        if changed {
            self.save_sets();
        }
    }

    /// Closes the add picker; what it added stays in the set.
    pub fn add_picker_closed(&mut self) {
        self.add_picker = None;
    }

    /// The picker's search text; empty when the picker is closed.
    #[must_use]
    pub fn add_picker_query(&self) -> &str {
        self.add_picker
            .as_ref()
            .map_or("", |picker| picker.query.as_str())
    }

    /// The picker's rows: the search hits, or for a blank query the whole library with the
    /// recently opened scores first, newest first.
    #[must_use]
    pub fn add_picker_rows(&self) -> Vec<PickerRow> {
        let Some(picker) = &self.add_picker else {
            return Vec::new();
        };
        let rows: Vec<&SearchRow> = match picker.rows.as_deref() {
            Some(hits) => hits.iter().collect(),
            None => {
                let recent = self.recent.keys();
                let mut rows: Vec<&SearchRow> = recent
                    .iter()
                    .filter_map(|key| self.search_rows.iter().find(|row| &row.note_key == key))
                    .collect();
                rows.extend(
                    self.search_rows
                        .iter()
                        .filter(|row| !recent.contains(&row.note_key)),
                );
                rows
            }
        };
        rows.into_iter()
            .map(|row| PickerRow {
                note_key: row.note_key.clone(),
                title: row.title.clone(),
                number: row.id.clone(),
                composer: row.composer_or_artist.clone(),
                in_set: picker.before.contains(&row.note_key),
                added: picker.added.iter().any(|(key, _)| *key == row.note_key),
                thumbnail: None,
            })
            .collect()
    }

    /// How many pieces this picker session added, for the picker's footer.
    #[must_use]
    pub fn add_picker_added_count(&self) -> usize {
        self.add_picker
            .as_ref()
            .map_or(0, |picker| picker.added.len())
    }

    /// Validates `fields` and replaces the set's name, date and notes.
    ///
    /// # Errors
    ///
    /// The validation error; the set is unchanged. An unknown id changes nothing.
    pub fn update_set(&mut self, id: &str, fields: SetFields) -> Result<(), SetFieldError> {
        let fields = fields.validate()?;
        if self.sets.update(id, fields, unix_now()) {
            self.save_sets();
        }
        Ok(())
    }

    /// Deletes the set; when it was open, the list of sets is shown instead.
    pub fn delete_set(&mut self, id: &str) {
        if !self.sets.delete(id) {
            return;
        }
        self.log_deleted(notae_sync::Kind::Set, id);
        if let Some(store) = &self.overlays {
            for (item_id, _) in store.all_for(id) {
                self.log_deleted(notae_sync::Kind::Drawing, &format!("{id}/{item_id}"));
            }
            store.remove_set(id);
        }
        self.save_sets();
        if self.section == LibrarySection::Set(id.to_owned()) {
            log_prefs_error(self.select_section(LibrarySection::Sets));
        }
    }

    /// Asks before deleting the set: [`UiModel::pending_delete_set_name`] names it until the
    /// user confirms or cancels.
    pub fn request_delete_set(&mut self, id: &str) {
        self.pending_delete_set = self.sets.get(id).map(|set| set.id.clone());
    }

    /// The name of the set waiting for delete confirmation.
    #[must_use]
    pub fn pending_delete_set_name(&self) -> Option<&str> {
        let id = self.pending_delete_set.as_deref()?;
        self.sets.get(id).map(|set| set.name.as_str())
    }

    /// Deletes the set the user was asked about.
    pub fn confirm_delete_set(&mut self) {
        if let Some(id) = self.pending_delete_set.take() {
            self.delete_set(&id);
        }
    }

    /// Keeps the set the user was asked about.
    pub fn cancel_delete_set(&mut self) {
        self.pending_delete_set = None;
    }

    /// Follows replaced PDFs: a piece whose key left the library takes the key of the entry at
    /// its path, and the changed file is saved.
    fn relink_saved_pieces(&mut self) {
        let library: Vec<(String, String)> = self
            .search_rows
            .iter()
            .map(|row| (row.note_key.clone(), row.relative_path.clone()))
            .collect();
        if self.favorites.relink(&library)
            && let Some(file) = &self.favorites_file
            && let Err(error) = self.favorites.save(file)
        {
            eprintln!("notae: cannot save favorites: {error}");
        }
        if self.score_notes.relink(&library) {
            self.save_score_notes();
        }
        if self.bar_notes.relink(&library) {
            self.save_bar_notes();
        }
        if let Some(store) = &self.overlays {
            for marks in store.all_scores() {
                let mut piece = PieceRef {
                    key: marks.key.clone(),
                    path: marks.path,
                };
                if piece.relink(&library) && store.relink_score(&marks.key, &piece.key) {
                    self.log_deleted(
                        notae_sync::Kind::Drawing,
                        &format!("{}{}", crate::sync::SCORE_DRAWING_PREFIX, marks.key),
                    );
                }
            }
        }
        if self.sets.relink(&library) {
            self.save_sets();
        }
        if self.recent.relink(&library)
            && let Some(file) = &self.recent_file
            && let Err(error) = self.recent.save(file)
        {
            eprintln!("notae: cannot save the recent list: {error}");
        }
    }

    fn save_sets(&self) {
        if let Some(file) = &self.sets_file
            && let Err(error) = self.sets.save(file)
        {
            eprintln!("notae: cannot save sets: {error}");
        }
    }

    /// The lists the sections draw on.
    #[must_use]
    pub fn section_context(&self) -> SectionContext<'_> {
        SectionContext {
            recent: self.recent.keys(),
            favorites: self.favorites.items(),
            sets: &self.sets,
        }
    }

    /// Loads the UI preferences from, and later saves them to, the file at `path`, and reopens
    /// the saved section and details (`set_ui_prefs_file`).
    pub fn set_ui_prefs_path(&mut self, path: PathBuf) {
        if let Some(file) = fs_store_file(&path) {
            self.set_ui_prefs_file(file);
        }
    }

    /// Loads the UI preferences from, and later saves them to, `file`, and reopens the saved
    /// section and details. A saved set that no longer exists opens the list of sets; the saved
    /// details wait for the library's rows, which close them if their score is gone.
    fn set_ui_prefs_file(&mut self, file: StoreFile) {
        self.ui_prefs = UiPrefs::load(&file);
        self.ui_prefs_file = Some(file);
        self.section = match LibrarySection::from_key(&self.ui_prefs.section) {
            LibrarySection::Set(id) if self.sets.get(&id).is_none() => LibrarySection::Sets,
            section => section,
        };
        self.selected.clone_from(&self.ui_prefs.selection);
        self.forget_missing_composer();
    }

    /// The current UI preferences.
    #[must_use]
    pub fn ui_prefs(&self) -> &UiPrefs {
        &self.ui_prefs
    }

    /// Chooses the library layout for every section, which from then on no longer follows the
    /// window, and persists a change.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the preferences cannot be saved; the choice stays in effect.
    pub fn set_library_view(&mut self, view: LibraryView) -> std::io::Result<()> {
        if self.ui_prefs.library_view_chosen && self.ui_prefs.library_view == view {
            return Ok(());
        }
        self.ui_prefs.library_view = view;
        self.ui_prefs.library_view_chosen = true;
        self.save_ui_prefs()
    }

    /// The library's layout: the user's choice once made, else the window's default, Relaxed
    /// from 600 dp wide (a tablet, a wide browser window) and Normal below it or before the
    /// window is known (#207).
    #[must_use]
    pub fn library_view(&self) -> LibraryView {
        match (self.ui_prefs.library_view_chosen, self.compact_window) {
            (true, _) => self.ui_prefs.library_view,
            (false, Some(false)) => LibraryView::Relaxed,
            (false, _) => LibraryView::Grid,
        }
    }

    /// Notes whether the window is under 600 dp wide, for the default layout. Not saved.
    pub fn set_compact_window(&mut self, compact: bool) {
        self.compact_window = Some(compact);
    }

    /// Chooses how All and a composer's scores are ordered and persists a change.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the preferences cannot be saved; the choice stays in effect.
    pub fn set_score_sort(&mut self, sort: ScoreSort) -> std::io::Result<()> {
        if self.ui_prefs.score_sort == sort {
            return Ok(());
        }
        self.ui_prefs.score_sort = sort;
        self.save_ui_prefs()
    }

    /// Narrows All and a composer's scores to the library layout's section at `index`, or shows
    /// them all with `None`, and persists a change. On Recent and Favorites it narrows that view
    /// alone, until the view changes, and saves nothing.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the preferences cannot be saved; the choice stays in effect.
    pub fn select_library_section(&mut self, index: Option<u32>) -> std::io::Result<()> {
        if self.has_view_filter() {
            self.view_filter.section = index;
            return Ok(());
        }
        if self.ui_prefs.library_section == index {
            return Ok(());
        }
        self.ui_prefs.library_section = index;
        self.save_ui_prefs()
    }

    /// Chooses how the Sets section orders its cards and persists a change.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the preferences cannot be saved; the choice stays in effect.
    pub fn set_sets_sort(&mut self, sort: SetsSort) -> std::io::Result<()> {
        if self.ui_prefs.sets_sort == sort {
            return Ok(());
        }
        self.ui_prefs.sets_sort = sort;
        self.save_ui_prefs()
    }

    /// Moves a set among the set cards on show, within its group: the archived sets or the others. The
    /// order on show becomes the user's own, and the section keeps it from then on.
    pub fn move_set(&mut self, set_id: &str, to: SetMove) {
        let prefs = &self.ui_prefs;
        let cards = crate::ui::browse::set_cards(
            &self.sets,
            prefs.sets_sort,
            &prefs.sets_order,
            unix_now(),
        );
        let Some(archived) = cards.iter().find(|c| c.id == set_id).map(|c| c.archived) else {
            return;
        };
        let (mut group, rest): (Vec<_>, Vec<_>) = cards
            .into_iter()
            .partition(|card| card.archived == archived);
        let Some(from) = group.iter().position(|card| card.id == set_id) else {
            return;
        };
        let last = group.len() - 1;
        let to = match to {
            SetMove::To(index) => index.min(last),
            SetMove::By(delta) => from
                .saturating_add_signed(isize::try_from(delta).unwrap_or(0))
                .min(last),
        };
        if to == from {
            return;
        }
        let card = group.remove(from);
        group.insert(to, card);
        self.ui_prefs.sets_order = group.into_iter().chain(rest).map(|card| card.id).collect();
        self.ui_prefs.sets_sort = SetsSort::Custom;
        self.ui_prefs.settings_modified = unix_now_ms();
        if let Err(error) = self.save_ui_prefs() {
            eprintln!("notae: cannot save the order of the sets: {error}");
        }
    }

    /// Puts a set into the archive, or back among the others, and saves it.
    pub fn archive_set(&mut self, set_id: &str, archived: bool) {
        if self.sets.archive(set_id, archived) {
            self.save_sets();
        }
    }

    /// Folds or unfolds the archive and persists a change.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the preferences cannot be saved; the choice stays in effect.
    pub fn set_sets_archive_collapsed(&mut self, collapsed: bool) -> std::io::Result<()> {
        if self.ui_prefs.sets_archive_collapsed == collapsed {
            return Ok(());
        }
        self.ui_prefs.sets_archive_collapsed = collapsed;
        self.save_ui_prefs()
    }

    /// The chosen library section's index, when the open library's layout has it.
    #[must_use]
    pub fn library_section(&self) -> Option<u32> {
        self.chosen_library_section().map(|(index, _)| index)
    }

    /// Whether the view is Recent or Favorites, which keep their filters to themselves.
    fn has_view_filter(&self) -> bool {
        matches!(
            self.section,
            LibrarySection::Recent | LibrarySection::Favorites
        )
    }

    /// Narrows Recent or Favorites to the scores naming `composer`, or shows them all with
    /// `None`, until the view changes. Elsewhere it opens that composer's scores, or All with
    /// `None`, as choosing the composer in the side panel does.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the preferences cannot be saved; the choice stays in effect.
    pub fn select_composer_filter(&mut self, composer: Option<String>) -> std::io::Result<()> {
        if self.has_view_filter() {
            self.view_filter.composer = composer;
            return Ok(());
        }
        self.select_section(composer.map_or(LibrarySection::All, LibrarySection::Composer))
    }

    /// The composer the view is narrowed to, spelled as [`UiModel::filter_composers`] lists it:
    /// the composer's own scores, or Recent's or Favorites' filter.
    #[must_use]
    pub fn composer_filter(&self) -> Option<String> {
        let chosen = match &self.section {
            LibrarySection::Composer(name) => name,
            _ if self.has_view_filter() => self.view_filter.composer.as_ref()?,
            _ => return None,
        };
        let key = chosen.to_lowercase();
        Some(
            self.filter_composers()
                .into_iter()
                .find(|composer| composer.name.to_lowercase() == key)
                .map_or_else(|| chosen.clone(), |composer| composer.name),
        )
    }

    /// The view's rows before its section and composer filters: Recent's or Favorites', or the
    /// whole library's for All and a composer.
    fn filter_base(&self) -> Vec<SearchRow> {
        if self.has_view_filter() {
            section_rows(&self.search_rows, &self.section, &self.section_context())
        } else {
            self.search_rows.clone()
        }
    }

    /// Indexes of the library layout's sections the section filter offers: those holding a
    /// score of the view (on All and a composer, every section).
    #[must_use]
    pub fn filter_sections(&self) -> Vec<u32> {
        let Some(layout) = self.library_layout.as_ref() else {
            return Vec::new();
        };
        if self.has_view_filter() {
            sections_present(&self.filter_base(), Some(layout))
        } else {
            (0..layout.sections.len())
                .filter_map(|index| u32::try_from(index).ok())
                .collect()
        }
    }

    /// The composers the composer filter offers: those of the view's scores, sorted ignoring
    /// case ([`composers`]).
    #[must_use]
    pub fn filter_composers(&self) -> Vec<ComposerCount> {
        composers(&self.filter_base())
    }

    fn chosen_library_section(&self) -> Option<(u32, &notae_domain::Section)> {
        let index = if self.has_view_filter() {
            self.view_filter.section?
        } else {
            self.ui_prefs.library_section?
        };
        let section = self
            .library_layout
            .as_ref()?
            .sections
            .get(usize::try_from(index).ok()?)?;
        Some((index, section))
    }

    /// The current section's rows as shown: narrowed to the chosen library section and in the
    /// chosen order ([`narrow_rows`]).
    fn shown_rows(&self) -> Vec<SearchRow> {
        // Favorites follow the sort as All does: by number they are in the library's order.
        let rows = if self.section == LibrarySection::Favorites {
            self.search_rows
                .iter()
                .filter(|row| self.favorites.contains(&row.note_key))
                .cloned()
                .collect()
        } else {
            section_rows(&self.search_rows, &self.section, &self.section_context())
        };
        narrow_rows(
            rows,
            &self.section,
            self.chosen_library_section().map(|(_, section)| section),
            self.view_filter.composer.as_deref(),
            self.ui_prefs.score_sort,
        )
    }

    /// Chooses where "Open" shows a score and persists a change.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the preferences cannot be saved; the choice stays in effect.
    pub fn set_open_scores_in(&mut self, choice: OpenScoresIn) -> std::io::Result<()> {
        if self.ui_prefs.open_scores_in == choice {
            return Ok(());
        }
        self.ui_prefs.open_scores_in = choice;
        self.ui_prefs.settings_modified = unix_now_ms();
        self.save_ui_prefs()
    }

    /// Chooses the viewer's layout, pages side by side and scale, and persists a change.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the preferences cannot be saved; the choice stays in effect.
    pub fn set_viewer_look(
        &mut self,
        layout: ViewerLayout,
        pages: ViewerPages,
        scale: ViewerScale,
    ) -> std::io::Result<()> {
        // The range the saved preferences accept, so a choice survives a restart.
        let scale = match scale {
            ViewerScale::Percent { value } => ViewerScale::Percent {
                value: value.clamp(
                    *crate::ui_prefs::VIEWER_PERCENT.start(),
                    *crate::ui_prefs::VIEWER_PERCENT.end(),
                ),
            },
            other => other,
        };
        let prefs = &mut self.ui_prefs;
        if (prefs.viewer_layout, prefs.viewer_pages, prefs.viewer_scale) == (layout, pages, scale) {
            return Ok(());
        }
        prefs.viewer_layout = layout;
        prefs.viewer_pages = pages;
        prefs.viewer_scale = scale;
        self.save_ui_prefs()
    }

    /// Chooses the version the viewer shows of every score, and persists a change.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the preferences cannot be saved; the choice stays in effect.
    pub fn set_viewer_version(&mut self, choice: VersionChoice) -> std::io::Result<()> {
        if self.ui_prefs.viewer_version.as_ref() == Some(&choice) {
            return Ok(());
        }
        self.ui_prefs.viewer_version = Some(choice);
        self.ui_prefs.settings_modified = unix_now_ms();
        self.save_ui_prefs()
    }

    /// Turns opening scores in their native notation on or off, and persists a change.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the preferences cannot be saved; the choice stays in effect.
    pub fn set_native_notation(&mut self, on: bool) -> std::io::Result<()> {
        if self.ui_prefs.native_notation == on {
            return Ok(());
        }
        self.ui_prefs.native_notation = on;
        self.ui_prefs.settings_modified = unix_now_ms();
        self.save_ui_prefs()
    }

    /// Makes the line-by-line view black on white paper, or back in the app's colours, and persists
    /// a change.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the preferences cannot be saved; the choice stays in effect.
    pub fn set_white_paper(&mut self, on: bool) -> std::io::Result<()> {
        if self.ui_prefs.white_paper == on {
            return Ok(());
        }
        self.ui_prefs.white_paper = on;
        self.save_ui_prefs()
    }

    /// Sets whether a tap on either side of the viewer turns the pages, and persists a change.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the preferences cannot be saved; the choice stays in effect.
    pub fn set_edge_taps(&mut self, on: bool) -> std::io::Result<()> {
        if self.ui_prefs.edge_taps == on {
            return Ok(());
        }
        self.ui_prefs.edge_taps = on;
        self.save_ui_prefs()
    }

    /// Sets how big the line-by-line view draws its notes, in percent of their printed size, and
    /// persists a change; a size outside [`crate::ui_prefs::NOTATION_SIZES`] is ignored.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the preferences cannot be saved; the choice stays in effect.
    pub fn set_notation_size(&mut self, percent: u16) -> std::io::Result<()> {
        if self.ui_prefs.notation_size == percent
            || !crate::ui_prefs::NOTATION_SIZES.contains(&percent)
        {
            return Ok(());
        }
        self.ui_prefs.notation_size = percent;
        self.save_ui_prefs()
    }

    /// Sets the ARGB colour `tool` draws in, and persists a change.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the preferences cannot be saved; the choice stays in effect.
    pub fn set_draw_color(
        &mut self,
        tool: crate::overlays::Tool,
        color: u32,
    ) -> std::io::Result<()> {
        let kept = match tool {
            crate::overlays::Tool::Pen => &mut self.ui_prefs.pen_color,
            crate::overlays::Tool::Highlighter => &mut self.ui_prefs.highlighter_color,
        };
        if *kept == color {
            return Ok(());
        }
        *kept = color;
        self.save_ui_prefs()
    }

    /// Sets the app's language from a locale tag (an unsupported one follows the system), and
    /// persists a change. `chosen` is true when the user picked it, which counts as a change to
    /// sync; false when the app reports the language it already uses.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the preferences cannot be saved; the choice stays in effect.
    pub fn set_language(&mut self, tag: &str, chosen: bool) -> std::io::Result<()> {
        let tag = crate::ui_prefs::LanguageChoice::from_tag(tag).tag();
        if self.ui_prefs.language == tag {
            return Ok(());
        }
        tag.clone_into(&mut self.ui_prefs.language);
        if chosen {
            self.ui_prefs.settings_modified = unix_now_ms();
        }
        self.save_ui_prefs()
    }

    /// Takes the language the system gives the app, for [`Self::names_in_english`]. Not saved.
    pub fn set_system_language(&mut self, tag: String) {
        self.system_language = tag;
    }

    /// Whether the library's section and tag names show in English: the chosen language, else the
    /// system's, which is English unless Polish. Until the app reports the system's, Polish, the
    /// language the library is written in.
    #[must_use]
    pub fn names_in_english(&self) -> bool {
        match crate::ui_prefs::LanguageChoice::from_tag(&self.ui_prefs.language) {
            crate::ui_prefs::LanguageChoice::English => true,
            crate::ui_prefs::LanguageChoice::Polish => false,
            crate::ui_prefs::LanguageChoice::System => {
                !self.system_language.is_empty()
                    && crate::ui_prefs::LanguageChoice::from_tag(&self.system_language)
                        != crate::ui_prefs::LanguageChoice::Polish
            }
        }
    }

    /// Remembers that a stylus touched the viewer.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the preferences cannot be saved; the choice stays in effect.
    pub fn set_stylus_seen(&mut self) -> std::io::Result<()> {
        if self.ui_prefs.stylus_seen {
            return Ok(());
        }
        self.ui_prefs.stylus_seen = true;
        self.save_ui_prefs()
    }

    /// Records that sets and favorites were exported just now, for Settings › Backup.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the preferences cannot be saved; the date stays in effect.
    pub fn record_export(&mut self) -> std::io::Result<()> {
        self.ui_prefs.last_export = unix_now_ms();
        self.save_ui_prefs()
    }

    /// Records that the first-run tour was finished or skipped (`shown`), or asks for it again.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the preferences cannot be saved; the choice stays in effect.
    pub fn set_tour_shown(&mut self, shown: bool) -> std::io::Result<()> {
        if self.ui_prefs.tour_shown == shown {
            return Ok(());
        }
        self.ui_prefs.tour_shown = shown;
        self.save_ui_prefs()
    }

    /// Collapses or expands the sidebar for one orientation and persists a change.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the preferences cannot be saved; the choice stays in effect.
    pub fn set_sidebar_collapsed(
        &mut self,
        portrait: bool,
        collapsed: bool,
    ) -> std::io::Result<()> {
        let slot = if portrait {
            &mut self.ui_prefs.sidebar_collapsed_portrait
        } else {
            &mut self.ui_prefs.sidebar_collapsed_landscape
        };
        if *slot == collapsed {
            return Ok(());
        }
        *slot = collapsed;
        self.save_ui_prefs()
    }

    fn save_ui_prefs(&self) -> std::io::Result<()> {
        match &self.ui_prefs_file {
            Some(file) => self.ui_prefs.save(file),
            None => Ok(()),
        }
    }

    /// Uses `cache` to look up row thumbnails.
    pub fn set_thumbnail_cache(&mut self, cache: ThumbnailCache) {
        self.thumbnails = Some(cache);
    }

    /// The thumbnail cache, once the Android entry point has created it.
    #[must_use]
    pub fn thumbnail_cache(&self) -> Option<&ThumbnailCache> {
        self.thumbnails.as_ref()
    }

    /// Records that the score with `note_key` was opened.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the list cannot be saved; the in-memory list is still updated.
    pub fn record_opened(&mut self, note_key: &str) -> std::io::Result<()> {
        let path = self
            .search_rows
            .iter()
            .find(|row| row.note_key == note_key)
            .map(|row| row.relative_path.as_str())
            .unwrap_or_default();
        self.recent.record_at(note_key, path, unix_now_ms());
        for dropped in self.recent.trim(crate::recent::RECENT_LIMIT) {
            self.log_deleted(notae_sync::Kind::Recent, &dropped);
        }
        match &self.recent_file {
            Some(file) => self.recent.save(file),
            None => Ok(()),
        }
    }

    /// Content keys of recently opened scores, newest first.
    #[must_use]
    pub fn recent(&self) -> &[String] {
        self.recent.keys()
    }

    /// The side-panel section on display.
    #[must_use]
    pub fn section(&self) -> &LibrarySection {
        &self.section
    }

    /// The large title of the section on display; an open set's title is its name.
    #[must_use]
    pub fn section_title(&self) -> SectionTitle {
        self.section.title(&self.sets)
    }

    /// Switches section, closes the details pane and remembers the section. A new view starts
    /// without Recent's or Favorites' filters.
    ///
    /// # Errors
    ///
    /// Returns the I/O error when the preferences cannot be saved; the section is still shown.
    pub fn select_section(&mut self, section: LibrarySection) -> std::io::Result<()> {
        if self.section != section {
            self.view_filter = ViewFilter::default();
        }
        self.section = section;
        self.reordering = false;
        self.selected = None;
        let key = self.section.key();
        if self.ui_prefs.section == key && self.ui_prefs.selection.is_none() {
            return Ok(());
        }
        self.ui_prefs.section = key;
        self.ui_prefs.selection = None;
        self.save_ui_prefs()
    }

    /// Shows All instead of a composer none of the loaded rows has. While no rows are loaded yet
    /// the composer is kept, since a saved choice is restored before the library arrives.
    fn forget_missing_composer(&mut self) {
        if matches!(self.section, LibrarySection::Composer(_))
            && !self.search_rows.is_empty()
            && section_rows(&self.search_rows, &self.section, &self.section_context()).is_empty()
        {
            self.section = LibrarySection::All;
        }
    }

    /// Rows for the current screen: search hits on the Search screen, the section otherwise.
    #[must_use]
    pub fn visible_rows(&self) -> Vec<SearchRow> {
        if matches!(self.state().screen(), crate::state::Screen::Search) {
            self.search_rows.clone()
        } else {
            self.shown_rows()
        }
    }

    /// Opens the details pane on the row with selection id `id` ([`row_id`]: a set row's item
    /// id, else the note key), or closes it with `None`. The choice is remembered, so the details
    /// reopen after Android ends the process.
    pub fn select_note(&mut self, id: Option<String>) {
        self.selected = id;
        self.remember_selection();
    }

    /// Saves the details' score with the UI preferences, when it changed.
    fn remember_selection(&mut self) {
        if self.ui_prefs.selection == self.selected {
            return;
        }
        self.ui_prefs.selection.clone_from(&self.selected);
        if let Err(error) = self.save_ui_prefs() {
            eprintln!("notae: cannot save UI preferences: {error}");
        }
    }

    /// The row shown in the details pane, if it is still in the library. Inside a set this is
    /// the selected copy of the piece, carrying its item id.
    #[must_use]
    pub fn selected_row(&self) -> Option<SearchRow> {
        let id = self.selected.as_deref()?;
        self.search_rows
            .iter()
            .find(|row| row_id(row) == id)
            .cloned()
            .or_else(|| {
                section_rows(&self.search_rows, &self.section, &self.section_context())
                    .into_iter()
                    .find(|row| !row.missing && row_id(row) == id)
            })
    }

    /// Closes the preview when its score left the library (or its set), so it cannot reopen if
    /// the same id later returns. Rows filtered by a search hold only its hits, so they are not
    /// checked until the whole library's rows return, which may be after Search closed.
    fn forget_missing_selection(&mut self) {
        let state = self.controller.state();
        if matches!(state.screen(), crate::state::Screen::Search)
            || !state.search().query.is_empty()
            || self.rows_filtered
        {
            return;
        }
        if self.selected.is_some() && self.selected_row().is_none() {
            self.selected = None;
            self.remember_selection();
        }
    }

    /// The previewed score's place among the current section's rows. `None` when no preview
    /// is open or the score is not in the section (for example a Search result).
    #[must_use]
    pub fn preview_neighbours(&self) -> Option<Neighbours> {
        let id = self.selected.as_deref()?;
        neighbours(&self.shown_rows(), id)
    }

    /// The metadata currently shown by the editor, if one is open.
    #[must_use]
    pub fn metadata_editor(&self) -> Option<&EditableMetadata> {
        self.metadata_editor.as_ref()
    }

    /// Error from the latest metadata load/save attempt, if any.
    #[must_use]
    pub fn metadata_error(&self) -> Option<&Failure> {
        self.metadata_error.as_ref()
    }

    /// Closes the editor and clears its error message.
    pub fn close_metadata_editor(&mut self) {
        self.metadata_editor = None;
        self.metadata_error = None;
    }

    /// Opens an editor while the worker loads the selected record.
    pub fn begin_metadata_edit(&mut self, note_key: String) {
        self.metadata_error = None;
        self.metadata_editor = Some(EditableMetadata {
            note_key,
            ..EditableMetadata::default()
        });
    }

    /// Applies a worker event to the UI-owned state and row projection.
    pub fn apply_operation_event(&mut self, event: OperationEvent) -> Result<(), EventError> {
        match event {
            OperationEvent::Started => {
                self.controller.set_rescan_phase(RescanPhase::Enumerating)?
            }
            OperationEvent::Indexing { total } => self
                .controller
                .set_rescan_phase(RescanPhase::Indexing { total })?,
            OperationEvent::RescanFinalizing { total } => {
                self.controller.begin_rescan_finalization(total)?;
            }
            OperationEvent::Progress { completed, total } => {
                self.controller.update_rescan_progress(completed, total)?;
            }
            OperationEvent::FileSucceeded { .. } | OperationEvent::FileFailed { .. } => {}
            OperationEvent::Canceled => self.controller.cancel_operation()?,
            OperationEvent::Completed {
                summary,
                query,
                rows,
            } => {
                self.latest_rescan = Some(summary);
                self.take_rows(&query, rows);
                self.startup_presentation = StartupPresentation::Ready;
                self.controller.complete_operation(summary);
                let mut shown = summary;
                let restored = self.automatic_scan == Some(AutomaticScan::Restored);
                if restored {
                    shown.package_problems = 0;
                }
                // Not at every start of the app: the user has seen the warning when the library was opened.
                self.result_warns =
                    !restored && (summary.sidecar_ignored || summary.package_problems > 0);
                if self.automatic_scan.take().is_some() && shown == RescanSummary::default() {
                    self.controller.dispatch(UiEvent::AcknowledgeOperation)?;
                }
            }
            OperationEvent::SearchRows { query, rows } => {
                self.startup_presentation = StartupPresentation::Ready;
                self.take_rows(&query, rows);
            }
            OperationEvent::PickerRows { query, rows } => {
                // Rows for an older query, or a closed picker, are stale.
                if let Some(picker) = &mut self.add_picker
                    && picker.query == query
                {
                    picker.rows = Some(rows);
                }
            }
            OperationEvent::IndexedCount(count) => {
                // A count changes no rows, and may follow a search's hits after Search closed,
                // before the whole library's rows return: checking the selection against those
                // hits would close the details.
                self.indexed_count = count;
                return Ok(());
            }
            OperationEvent::LibraryLayout(layout) => {
                self.set_library_layout(layout);
                return Ok(());
            }
            OperationEvent::MetadataLoaded(metadata) => {
                self.metadata_error = None;
                self.metadata_editor = Some(metadata);
            }
            OperationEvent::MetadataSaved { query, rows } => {
                self.take_rows(&query, rows);
                self.close_metadata_editor();
            }
            OperationEvent::MetadataFailed { failure } => {
                self.metadata_error = Some(failure);
            }
            OperationEvent::Failed { failure } => {
                self.controller.fail_operation(failure);
                self.startup_presentation = StartupPresentation::Ready;
            }
        }
        // Until the first rows arrive, a restored selection cannot be checked against them.
        if self.startup_presentation == StartupPresentation::Ready {
            self.forget_missing_selection();
        }
        self.forget_missing_composer();
        Ok(())
    }

    /// Clears a successful result once it has been visible for [`RESULT_VISIBLE_FOR`].
    ///
    /// `now` is sampled by the caller; the first call that sees a result starts its clock.
    /// Failures, and results that warn about the library's package, are never cleared here.
    /// Returns whether the banner changed.
    pub fn expire_finished_result(&mut self, now: web_time::Instant) -> bool {
        if !matches!(
            self.controller.state().operation(),
            OperationState::Completed { .. }
        ) || self.result_warns
        {
            self.result_shown_at = None;
            return false;
        }
        let shown_at = *self.result_shown_at.get_or_insert(now);
        if now.saturating_duration_since(shown_at) < RESULT_VISIBLE_FOR {
            return false;
        }
        self.result_shown_at = None;
        self.controller
            .dispatch(UiEvent::AcknowledgeOperation)
            .is_ok()
    }

    /// Whether a new library scan can be started from shared app chrome.
    #[must_use]
    pub fn rescan_enabled(&self) -> bool {
        self.controller.state().operation() == &crate::state::OperationState::Idle
    }

    /// Operation and library status for the banner and Settings.
    #[must_use]
    pub fn status(&self) -> UiStatus {
        UiStatus {
            operation: self.controller.state().operation().clone(),
            latest_rescan: self.latest_rescan,
            indexed_count: self.indexed_count,
            no_text_count: self
                .search_rows
                .iter()
                .filter(|row| row.text_pending)
                .count(),
        }
    }

    /// Returns the current [`AppState`].
    #[must_use]
    pub fn state(&self) -> &AppState {
        self.controller.state()
    }

    /// Apply a `UiEvent` to the underlying controller. Convenience for
    /// the UI's callback wiring.
    ///
    /// # Errors
    ///
    /// Returns [`EventError::OperationAlreadyInProgress`] when an event
    /// would overlap an existing rescan. The UI is supposed to
    /// disable the relevant controls while the operation is in flight,
    /// so this is a guard rather than a control-flow signal.
    pub fn dispatch(&mut self, event: UiEvent) -> Result<Transition, EventError> {
        self.controller.dispatch(event)
    }

    /// Forgets the operation of a retired worker, so the next library starts idle.
    pub fn reset_operation(&mut self) {
        self.controller.reset_operation();
    }

    /// The "Rescan" button handler. Forwards to
    /// [`AppController::dispatch`] with [`UiEvent::RequestRescan`].
    pub fn start_rescan(&mut self) -> Result<Transition, EventError> {
        self.automatic_scan = None;
        self.dispatch(UiEvent::RequestRescan)
    }

    /// Starts the scan that opening the library runs by itself: unlike [`Self::start_rescan`],
    /// it leaves no banner when it changed nothing. Problems in the package count as a change only
    /// for [`AutomaticScan::Opened`], or every start would repeat them.
    pub fn start_automatic_rescan(
        &mut self,
        scan: AutomaticScan,
    ) -> Result<Transition, EventError> {
        let transition = self.dispatch(UiEvent::RequestRescan);
        self.automatic_scan = transition.is_ok().then_some(scan);
        transition
    }
}

/// The "Add to set…" checklist: the piece and the set order it opened with.
struct AddToSet {
    key: String,
    order: Vec<String>,
}

/// The add picker's session over one set.
struct AddPicker {
    set_id: String,
    /// Content keys of the pieces in the set when the picker opened.
    before: HashSet<String>,
    /// `(content key, item id)` of each piece this session added, oldest first.
    added: Vec<(String, String)>,
    query: String,
    /// The worker's rows for `query`; `None` lists the whole library.
    rows: Option<Vec<SearchRow>>,
}

/// The store file at `path`, or `None` (reported) when its directory cannot be used.
fn fs_store_file(path: &Path) -> Option<StoreFile> {
    match StoreFile::fs(path) {
        Ok(file) => Some(file),
        Err(error) => {
            eprintln!("notae: cannot use {}: {error}", path.display());
            None
        }
    }
}

fn log_prefs_error(result: std::io::Result<()>) {
    if let Err(error) = result {
        eprintln!("notae: cannot save UI preferences: {error}");
    }
}

impl Default for UiModel {
    fn default() -> Self {
        Self::new()
    }
}

/// What the shared operation banner shows, projected once from [`OperationState`] so
/// Library, Search and Settings always agree.
#[derive(Debug, Clone, PartialEq)]
pub struct OperationBanner {
    /// The work in progress or its outcome; `None` when idle.
    pub message: Option<StatusMessage>,
    /// Whether work is in progress.
    pub busy: bool,
    /// Whether the banner reports a failure.
    pub failed: bool,
    /// Determinate progress in `0.0..=1.0` derived from worker counts; `None` while no real
    /// total exists (the bar is then indeterminate). `Some(0.0)` is a known, empty `0 of N`.
    pub fraction: Option<f32>,
    /// Whether the user can still cancel.
    pub cancel_enabled: bool,
    /// Whether the user can dismiss an outcome.
    pub acknowledge_enabled: bool,
}

impl OperationBanner {
    /// Projects `operation` into banner fields.
    #[must_use]
    pub fn project(operation: &OperationState) -> Self {
        let message = match operation {
            OperationState::Idle => None,
            OperationState::Rescan { phase } => Some(match *phase {
                RescanPhase::Enumerating => StatusMessage::ScanningLibrary,
                RescanPhase::Indexing { total } => StatusMessage::Indexing { total },
                RescanPhase::ReadingText { completed, total } => {
                    StatusMessage::ReadingText { completed, total }
                }
            }),
            OperationState::Completed { summary } => Some(StatusMessage::Finished(*summary)),
            OperationState::Failed { failure } => Some(StatusMessage::Failed {
                failure: failure.clone(),
            }),
        };
        let fraction = match operation {
            OperationState::Rescan {
                phase: RescanPhase::ReadingText { completed, total },
            } if *total > 0 => Some((*completed as f32 / *total as f32).clamp(0.0, 1.0)),
            _ => None,
        };
        Self {
            message,
            busy: matches!(operation, OperationState::Rescan { .. }),
            failed: matches!(operation, OperationState::Failed { .. }),
            fraction,
            cancel_enabled: matches!(
                operation,
                OperationState::Rescan { phase } if phase.is_cancellable()
            ),
            acknowledge_enabled: matches!(
                operation,
                OperationState::Completed { .. } | OperationState::Failed { .. }
            ),
        }
    }
}

/// A view over [`StorageState`] that drops the contained source or
/// root. The UI uses it to pick which screen to show without
/// having to clone the underlying `Box<dyn PdfCatalog>` (which is not
/// `Clone`).
#[derive(Debug, Clone)]
pub enum StorageStateKindView {
    /// No library root chosen yet.
    Unconfigured,
    /// A library root is open and the catalog is ready.
    Ready {
        /// The library's display name.
        display_name: String,
    },
    /// The previously-chosen root's persisted permission was revoked.
    /// The string is the root's display name, used as the body text
    /// of the recovery screen.
    PermissionLost(String),
    /// Storage failed in a way the user has to dismiss; the setup
    /// screen shows the error.
    Error(StorageError),
}

impl UiModel {
    /// Returns the [`StorageStateKindView`] of the current storage
    /// state. The view drops the contained source or root.
    ///
    /// It never waits for the worker: the ready root's name comes from the copy
    /// [`UiModel::set_storage`] made.
    #[must_use]
    pub fn storage_kind(&self) -> StorageStateKindView {
        let guard = self.storage.lock().unwrap_or_else(PoisonError::into_inner);
        match &*guard {
            StorageState::Unconfigured => StorageStateKindView::Unconfigured,
            StorageState::Ready(_) => StorageStateKindView::Ready {
                display_name: self
                    .ready_root
                    .as_ref()
                    .map_or_else(String::new, |root| root.display_name().to_owned()),
            },
            StorageState::PermissionLost(root) => {
                StorageStateKindView::PermissionLost(root.display_name().to_owned())
            }
            StorageState::Error(error) => StorageStateKindView::Error(error.clone()),
        }
    }
}

/// Recent's or Favorites' own filters: an index into the library layout's sections and a
/// composer's name.
#[derive(Debug, Clone, Default)]
struct ViewFilter {
    section: Option<u32>,
    composer: Option<String>,
}
