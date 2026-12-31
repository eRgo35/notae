//! What Kotlin renders: one [`Snapshot`] of everything on screen.
//!
//! The records here mirror the core's own view types in the shape UniFFI carries: named fields
//! on every enum variant, counts as `u32`, no lifetimes. Core types that already have that shape
//! ([`RowStatus`], [`Failure`], [`LibraryView`], [`SetFieldError`], [`PickerRow`]) are exported
//! as they are. Nothing here is display text: Kotlin formats every title, count, date and status
//! from these values.

use std::collections::{HashMap, HashSet};

use notae_domain::{Layout, Notation, NotationKind, PageRanges, SIDECAR_NOTATION, Version};

use crate::backup::{ImportFile, plan_import};
use crate::overlays::{Overlay, line_pages};
use crate::sets::SetFieldError;
use crate::state::OperationState;
use crate::storage::StorageError;
use crate::sync::SyncInfo;
use crate::text::{self, Failure, RowStatus};
use crate::thumbnails::ThumbnailCache;
use crate::ui::browse;
use crate::ui::search::{SearchRow, split_snippet};
use crate::ui::viewer::SetPlace;
use crate::ui::{OperationBanner, PickerRow, StartupPresentation, StorageStateKindView, UiModel};
use crate::ui_prefs::{
    LibraryView, OpenScoresIn, ScoreSort, SetsSort, VersionChoice, ViewerLayout, ViewerPages,
    ViewerScale,
};

/// Everything Kotlin needs to draw the app.
///
/// Snapshots reach Kotlin from more than one thread. Each carries a [`Snapshot::revision`]
/// that grows with every change; Kotlin ignores a snapshot older than the one it shows.
#[derive(Debug, Clone, PartialEq, serde::Serialize, uniffi::Record)]
pub struct Snapshot {
    /// Grows by one with every change to the state; two snapshots with the same revision are
    /// equal.
    pub revision: u64,
    /// The screen on display.
    pub screen: Screen,
    /// The section's key, as in [`SectionEntry::key`]; `set:<id>` inside a set.
    pub section_key: String,
    /// The large title above the rows.
    pub title: SectionTitle,
    /// The line under the title.
    pub subtitle: Subtitle,
    /// The open set's notes.
    pub set_notes: Option<String>,
    /// The fixed side-panel sections, with their counts.
    pub sections: Vec<SectionEntry>,
    /// The composers, sorted ignoring case.
    pub composers: Vec<ComposerEntry>,
    /// The rows to show: the search results on [`Screen::Search`], the section's scores
    /// otherwise (inside a set, its pieces in set order).
    pub rows: Vec<Row>,
    /// The open set's items, pieces and notes, in set order; empty outside a set and on
    /// [`Screen::Search`].
    pub set_entries: Vec<SetEntry>,
    /// The Sets section's folder cards, most recently edited first.
    pub set_cards: Vec<SetCard>,
    /// The details screen's score, when it is open.
    pub selection: Option<Selection>,
    /// The [`Snapshot::selection`] is a search result chosen on [`Screen::Search`], drawn over
    /// it: Back returns to the results. Otherwise Search is drawn over the details (ruling R45).
    pub details_over_search: bool,
    /// Notae's viewer, drawn over everything else while it is open.
    pub viewer: Option<Viewer>,
    /// The pieces of the set around the viewer's, itself included, two each way, in the set's
    /// order, so that the app can scroll on into them; empty outside a set.
    pub viewer_near: Vec<Viewer>,
    /// The search field and scope.
    pub search: SearchBox,
    /// The operation banner.
    pub banner: Banner,
    /// Whether "Scan library" is enabled.
    pub rescan_enabled: bool,
    /// What the Settings screen shows.
    pub settings: SettingsInfo,
    /// The saved layout choices.
    pub layout: LayoutPrefs,
    /// The open library's sections and scrollbar step, when its package gives a layout.
    pub library_layout: Option<LibraryLayout>,
    /// Index into [`LibraryLayout::sections`] of the section All and a composer's scores are
    /// narrowed to; `None` when every score shows, also when the layout lacks the chosen one.
    pub library_section: Option<u32>,
    /// Indexes into [`LibraryLayout::sections`] the section chip offers: the sections holding a
    /// score of the view (every one on All and a composer's scores).
    pub filter_sections: Vec<u32>,
    /// The composers the composer chip offers: those of the view's scores, sorted ignoring case.
    pub filter_composers: Vec<ComposerEntry>,
    /// The composer the view is narrowed to: a composer's scores, or Recent's or Favorites'
    /// composer filter.
    pub composer_filter: Option<String>,
    /// Reorder mode is on in the open set: Kotlin shows its items as a list with move
    /// controls, whatever [`LayoutPrefs::library_view`] says.
    pub reordering: bool,
    /// The set dialog, while it is open.
    pub set_dialog: Option<SetDialog>,
    /// The question before removing a piece with drawings, while it is open.
    pub remove_item: Option<RemoveItemConfirmation>,
    /// The delete confirmation, while it is open.
    pub delete_set: Option<DeleteSetConfirmation>,
    /// The metadata editor, while it is open.
    pub metadata_editor: Option<MetadataDraft>,
    /// The "Add to set…" sheet, while it is open.
    pub add_to_set: Option<AddToSetSheet>,
    /// The add picker, while it is open over a set.
    pub add_picker: Option<AddPicker>,
    /// Why the last PDF could not be opened; cleared by the next successful open.
    pub pdf_open_error: Option<PdfOpenError>,
    /// Neither favorites nor sets exist yet, so the setup screen may offer "Import from a
    /// previous Notae".
    pub import_available: bool,
    /// The import confirmation, while a read export file waits for Import or Cancel.
    pub import_confirmation: Option<ImportConfirmation>,
    /// The app's language: `""` (follow the system), `en` or `pl`.
    #[uniffi(default = "")]
    pub language: String,
    /// Where sync stands, for the Sync card.
    pub sync: SyncInfo,
    /// The first-run tour is due: a library is open and the tour was not shown.
    #[uniffi(default = false)]
    pub show_tour: bool,
}

/// The screen on display. The details screen is [`Snapshot::selection`] over the library.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Enum)]
#[serde(tag = "type")]
pub enum Screen {
    /// A saved library and its first rows are being restored; show "Loading library…".
    Loading,
    /// No library is open.
    Setup {
        /// Why.
        setup: SetupScreen,
    },
    /// The library.
    Library,
    /// The search screen.
    Search,
    /// The settings screen.
    Settings,
    /// The open-source licenses, over Settings; Kotlin holds their text.
    Licenses,
}

/// Why no library is open.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Enum)]
#[serde(tag = "type")]
pub enum SetupScreen {
    /// No folder was chosen yet.
    Unconfigured,
    /// The saved folder can no longer be read; offer to pick it again.
    PermissionLost {
        /// The folder's display name.
        folder: String,
    },
    /// Opening the library failed; show the error above the folder button.
    Error {
        /// What failed.
        error: SetupError,
    },
}

/// Why opening the library failed ([`StorageError`]).
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Enum)]
#[serde(tag = "type")]
pub enum SetupError {
    /// The picker was dismissed.
    Cancelled,
    /// The choice was not a folder.
    NotADirectory,
    /// The folder's permission was revoked.
    PermissionLost,
    /// The platform refused the permission.
    PermissionDenied,
    /// Anything else, such as an unreadable local index.
    Other {
        /// The platform's or the database's own message.
        detail: String,
    },
}

impl From<&StorageError> for SetupError {
    fn from(error: &StorageError) -> Self {
        match error {
            StorageError::Cancelled => Self::Cancelled,
            StorageError::NotADirectory => Self::NotADirectory,
            StorageError::PermissionLost => Self::PermissionLost,
            StorageError::PermissionDenied => Self::PermissionDenied,
            StorageError::Other(detail) => Self::Other {
                detail: detail.clone(),
            },
        }
    }
}

/// A section's title ([`text::SectionTitle`]).
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Enum)]
#[serde(tag = "type")]
pub enum SectionTitle {
    /// "All scores".
    All,
    /// "Recent".
    Recent,
    /// "Favorites".
    Favorites,
    /// "Sets"; also the title of a set that no longer exists.
    Sets,
    /// A composer's section.
    Composer {
        /// The composer's name.
        name: String,
    },
    /// An open set.
    Set {
        /// The set's name.
        name: String,
    },
}

impl From<text::SectionTitle> for SectionTitle {
    fn from(title: text::SectionTitle) -> Self {
        match title {
            text::SectionTitle::All => Self::All,
            text::SectionTitle::Recent => Self::Recent,
            text::SectionTitle::Favorites => Self::Favorites,
            text::SectionTitle::Sets => Self::Sets,
            text::SectionTitle::Composer(name) => Self::Composer { name },
            text::SectionTitle::Set(name) => Self::Set { name },
        }
    }
}

/// The line under the title.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Enum)]
#[serde(tag = "type")]
pub enum Subtitle {
    /// "N scores".
    Scores {
        /// The number of rows.
        count: u32,
    },
    /// "N sets · recently edited first".
    Sets {
        /// The number of sets.
        count: u32,
    },
    /// An open set's date, then its pieces and notes ([`text::SetSubtitle`]).
    Set {
        /// ISO `YYYY-MM-DD`, if the set has a date.
        date: Option<String>,
        /// Pieces, counting each copy of a repeated piece.
        pieces: u32,
        /// Text notes.
        notes: u32,
    },
}

/// A fixed side-panel section.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct SectionEntry {
    /// The key to pass back in [`Action::SelectSection`](super::Action::SelectSection):
    /// `all`, `recent`, `favorites` or `sets`.
    pub key: String,
    /// The section's label.
    pub title: SectionTitle,
    /// Scores in the section; sets for `sets`.
    pub count: u32,
}

/// A composer in the side panel.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct ComposerEntry {
    /// The key to pass back in [`Action::SelectSection`](super::Action::SelectSection).
    pub key: String,
    /// The composer's name, as the first score in library order spells it.
    pub name: String,
    /// The composer's scores.
    pub count: u32,
}

/// One score row or card.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct Row {
    /// The id that selects this row: its set item id inside a set, so each copy of a repeated
    /// piece is its own row, and its content key elsewhere. Stable; use it as the list key.
    pub selection_id: String,
    /// The score's content key.
    pub note_key: String,
    /// The score number, when one is assigned.
    pub number: Option<String>,
    /// The title.
    pub title: String,
    /// The composer or artist, when known.
    pub composer: Option<String>,
    /// The tags, in their stable order.
    pub tags: Vec<String>,
    /// The indexing state, or missing from the library.
    pub status: RowStatus,
    /// The PDF has no extractable text; counted in Settings, not shown on the row.
    pub text_pending: bool,
    /// The PDF's path below the library root.
    pub relative_path: String,
    /// Where the title came from.
    pub title_origin: Origin,
    /// Where the composer came from.
    pub composer_origin: Origin,
    /// The matching text around a search hit.
    pub snippet: Option<Snippet>,
    /// The set item this row shows; `None` outside a set.
    pub item_id: Option<String>,
    /// The open set's item last opened, shown highlighted with "Just opened"; only one per set.
    pub just_opened: bool,
    /// The item's one-based number in its set, counting notes; `None` outside a set.
    pub position: Option<u32>,
    /// A set's piece whose PDF is no longer in the library.
    pub missing: bool,
    /// Whether the score is starred.
    pub favorite: bool,
    /// The first-page PNG, once a scan has rendered it.
    pub thumbnail: Option<String>,
    /// The score note, shown wherever the score is.
    pub score_note: Option<String>,
    /// The set note on this occurrence of the piece; `None` outside a set.
    pub set_note: Option<String>,
    /// How many versions the viewer offers of the score (the sidecar's, or its old page sets
    /// as Chant and Modern); 0 when it shows the PDF's pages as they are.
    #[uniffi(default = 0)]
    pub versions: u32,
}

/// Where a metadata value came from ([`notae_domain::MetadataOrigin`]).
#[derive(Debug, Clone, Copy, PartialEq, Eq, serde::Serialize, uniffi::Enum)]
pub enum Origin {
    /// Parsed from the file name.
    FilenameDerived,
    /// Imported from a desktop sidecar by an earlier version.
    PcImported,
    /// Edited in the app.
    Manual,
    /// Not known.
    Unset,
}

impl From<notae_domain::MetadataOrigin> for Origin {
    fn from(origin: notae_domain::MetadataOrigin) -> Self {
        match origin {
            notae_domain::MetadataOrigin::FilenameDerived => Self::FilenameDerived,
            notae_domain::MetadataOrigin::PcImported => Self::PcImported,
            notae_domain::MetadataOrigin::Manual => Self::Manual,
            notae_domain::MetadataOrigin::Unset => Self::Unset,
        }
    }
}

/// A search hit's text, split around its first match ([`split_snippet`]).
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct Snippet {
    /// The text before the match; a long lead starts with "…".
    pub before: String,
    /// The matched text, shown highlighted.
    pub hit: String,
    /// The text after the match.
    pub after: String,
}

/// One item of the open set.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Enum)]
#[serde(tag = "type")]
#[allow(
    clippy::large_enum_variant,
    reason = "UniFFI lowers the row by value; a short list per snapshot"
)]
pub enum SetEntry {
    /// A piece; [`Row::position`] numbers it.
    Piece {
        /// The piece's row.
        row: Row,
    },
    /// A text note between pieces.
    Note {
        /// One-based position in the set.
        position: u32,
        /// The set item's id.
        item_id: String,
        /// The note's text.
        text: String,
    },
}

/// One folder card of the Sets section.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct SetCard {
    /// The set's id.
    pub id: String,
    /// The set's name.
    pub name: String,
    /// ISO `YYYY-MM-DD`, if the set has a date.
    pub date: Option<String>,
    /// Items, pieces and notes.
    pub count: u32,
    /// Pieces among them.
    pub pieces: u32,
    /// Notes among them.
    pub notes: u32,
    /// When the set was last edited.
    pub edited: Edited,
    /// Thumbnail paths of the set's first pieces, in set order; `None` is a blank page.
    pub previews: Vec<Option<String>>,
    /// A piece in the set has drawings, so Share offers "Include drawings".
    pub has_drawings: bool,
    /// In the archive: these cards come after all the others.
    pub archived: bool,
}

/// When a set was last edited ([`text::Edited`]).
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Enum)]
#[serde(tag = "type")]
pub enum Edited {
    /// Earlier today.
    Today,
    /// Yesterday.
    Yesterday,
    /// Two days ago or more.
    On {
        /// ISO `YYYY-MM-DD`.
        date: String,
    },
}

impl From<text::Edited> for Edited {
    fn from(edited: text::Edited) -> Self {
        match edited {
            text::Edited::Today => Self::Today,
            text::Edited::Yesterday => Self::Yesterday,
            text::Edited::On(date) => Self::On { date },
        }
    }
}

/// The details screen's score and its place in the section.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct Selection {
    /// The score.
    pub row: Row,
    /// The previous row's selection id; `None` on the first row or outside the section.
    pub previous: Option<String>,
    /// The next row's selection id; `None` on the last row or outside the section.
    pub next: Option<String>,
    /// "X of Y"; `None` when the score is not in the section (a search result).
    pub position: Option<PositionOf>,
}

/// "X of Y" ([`text::PositionOf`]).
#[derive(Debug, Clone, Copy, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct PositionOf {
    /// One-based index of the row.
    pub position: u32,
    /// Rows in the section.
    pub total: u32,
}

/// The search field and scope.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct SearchBox {
    /// The text.
    pub query: String,
    /// The selected chip.
    pub scope: SearchScope,
}

/// Which fields a search looks in ([`notae_index::SearchScope`]).
#[derive(Debug, Clone, Copy, PartialEq, Eq, serde::Serialize, serde::Deserialize, uniffi::Enum)]
pub enum SearchScope {
    /// All.
    Everything,
    /// Titles, numbers and file names.
    Titles,
    /// Composers.
    Composers,
    /// Tags.
    Tags,
    /// Lyrics and other page text.
    Text,
}

impl From<notae_index::SearchScope> for SearchScope {
    fn from(scope: notae_index::SearchScope) -> Self {
        match scope {
            notae_index::SearchScope::Everything => Self::Everything,
            notae_index::SearchScope::Titles => Self::Titles,
            notae_index::SearchScope::Composers => Self::Composers,
            notae_index::SearchScope::Tags => Self::Tags,
            notae_index::SearchScope::Text => Self::Text,
        }
    }
}

impl From<SearchScope> for notae_index::SearchScope {
    fn from(scope: SearchScope) -> Self {
        match scope {
            SearchScope::Everything => Self::Everything,
            SearchScope::Titles => Self::Titles,
            SearchScope::Composers => Self::Composers,
            SearchScope::Tags => Self::Tags,
            SearchScope::Text => Self::Text,
        }
    }
}

/// The operation banner ([`OperationBanner`]).
#[derive(Debug, Clone, PartialEq, serde::Serialize, uniffi::Record)]
pub struct Banner {
    /// The work in progress or its outcome; `None` hides the banner.
    pub message: Option<StatusMessage>,
    /// Work is in progress.
    pub busy: bool,
    /// The banner reports a failure.
    pub failed: bool,
    /// Progress in `0.0..=1.0`; `None` for an indeterminate bar.
    pub fraction: Option<f32>,
    /// Cancel is enabled.
    pub cancel_enabled: bool,
    /// Dismiss is enabled.
    pub acknowledge_enabled: bool,
}

/// The banner's message ([`text::StatusMessage`]).
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Enum)]
#[serde(tag = "type")]
pub enum StatusMessage {
    /// "Scanning library…".
    ScanningLibrary,
    /// "Indexing N PDFs…".
    Indexing {
        /// PDFs found.
        total: u32,
    },
    /// "Reading PDF text and thumbnails: X of N".
    ReadingText {
        /// PDFs finished.
        completed: u32,
        /// PDFs in the pass.
        total: u32,
    },
    /// "Finished: …".
    Finished {
        /// What the scan changed.
        summary: ScanSummary,
    },
    /// The operation failed.
    Failed {
        /// Why.
        failure: Failure,
    },
}

/// What a scan changed ([`RescanSummary`](crate::operations::events::RescanSummary)).
#[derive(Debug, Clone, Copy, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct ScanSummary {
    /// PDFs new to the index.
    pub added: u32,
    /// PDFs whose content changed.
    pub updated: u32,
    /// PDFs found at a new path.
    pub moved: u32,
    /// PDFs no longer in the library.
    pub deleted: u32,
    /// PDFs whose note number clashes with another.
    pub conflicts: u32,
    /// PDFs that could not be read or indexed, one per file.
    pub failures: u32,
    /// The library's `.notae/library.json` could not be parsed, so the scan ran without it.
    pub sidecar_ignored: bool,
    /// What `.notae/library.json` got wrong: one for an invalid layout, one for each score whose
    /// page sets are invalid, and one for each entry that does not match its file.
    pub package_problems: u32,
}

impl From<crate::operations::events::RescanSummary> for ScanSummary {
    fn from(summary: crate::operations::events::RescanSummary) -> Self {
        Self {
            added: count(summary.added),
            updated: count(summary.updated),
            moved: count(summary.moved),
            deleted: count(summary.deleted),
            conflicts: count(summary.conflicts),
            failures: count(summary.failures),
            sidecar_ignored: summary.sidecar_ignored,
            package_problems: count(summary.package_problems),
        }
    }
}

/// What the Settings screen shows.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct SettingsInfo {
    /// The open library folder's display name.
    pub library_name: Option<String>,
    /// Scores in the index.
    pub indexed_count: u32,
    /// PDFs without extractable text.
    pub no_text_count: u32,
    /// The last scan this session.
    pub latest_scan: Option<ScanSummary>,
    /// The outcome of the last "Export sets", until Settings is opened again.
    pub export: Option<ExportStatus>,
    /// The outcome of the last import, until Settings is opened or another import starts.
    pub import_status: Option<ImportStatus>,
    /// When sets and favorites were last exported from this device, in unix ms; `None` when never.
    pub last_export: Option<i64>,
}

/// The outcome of an export.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Enum)]
#[serde(tag = "type")]
pub enum ExportStatus {
    /// "Favorites and sets exported".
    Exported,
    /// "Could not export sets: …" followed by `detail`.
    Failed {
        /// The platform's own message.
        detail: String,
    },
}

/// The outcome of an import.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Enum)]
#[serde(tag = "type")]
pub enum ImportStatus {
    /// "Favorites and sets imported".
    Imported,
    /// "Could not import sets: …" followed by why.
    Failed {
        /// Why.
        error: ImportError,
    },
}

/// Why an import file was not imported ([`BackupError`](crate::backup::BackupError), or the
/// platform could not read it).
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Enum)]
#[serde(tag = "type")]
pub enum ImportError {
    /// The file is not a Notae export.
    NotNotae,
    /// The file was written by a newer version of Notae.
    UnsupportedVersion,
    /// The file is a Notae export but cannot be read.
    Invalid,
    /// The file picker could not run or the file could not be read.
    Unreadable {
        /// The platform's own message.
        detail: String,
    },
}

/// The confirmation before an import: "Import N sets?" and the current sets it replaces.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct ImportConfirmation {
    /// The sets in the file.
    pub sets: u32,
    /// The current names of the sets the file replaces (same id), in file order.
    pub replaced: Vec<String>,
    /// The review of a shared set file; `None` for an export file.
    pub shared: Option<SharedSetReview>,
}

/// The review before adding a shared set: how its pieces match the library.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct SharedSetReview {
    /// The shared set's name.
    pub name: String,
    /// How many pieces matched a score in the library.
    pub matched: u32,
    /// The pieces no score in the library matched, in set order.
    pub unmatched: Vec<UnmatchedPiece>,
    /// A set with the same id exists: offer Replace or Keep both.
    pub exists: bool,
}

/// A shared piece no score in the library matched, as the sender's library knew it.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct UnmatchedPiece {
    /// The score's number.
    pub number: Option<String>,
    /// The score's title.
    pub title: String,
}

/// "Remove “title”?" before a piece with drawings leaves a set.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct RemoveItemConfirmation {
    /// The set item.
    pub item_id: String,
    /// The piece's title.
    pub title: String,
}

/// The score on Notae's viewer.
#[derive(Debug, Clone, PartialEq, serde::Serialize, uniffi::Record)]
pub struct Viewer {
    /// The library folder the score's PDF is in, as [`super::Effect::OpenPdf`]'s `uri`.
    pub uri: String,
    /// The score, with its score note and, in a set, its item id and set note.
    pub row: Row,
    /// The set it was opened from; Previous and Next move within it.
    pub set_id: Option<String>,
    /// That set's name, which labels the set note.
    pub set_name: Option<String>,
    /// A piece before it in the set.
    pub has_previous: bool,
    /// A piece after it in the set.
    pub has_next: bool,
    /// Its place among the set's pieces, skipping text notes and pieces not in the library.
    pub set_position: Option<PositionOf>,
    /// A piece of that set has native notation, so its pieces without any are sized like it.
    pub set_has_lines: bool,
    /// Show "Scores now open in Notae. Change it in Settings."
    pub show_hint: bool,
    /// The drawings shown: the set item's own ("In this set only"), else the score's, which
    /// show wherever it opens.
    pub overlay: Option<Overlay>,
    /// The drawings are the set item's own: the drawing toolbar's "In this set only" is on.
    pub overlay_set_only: bool,
    /// The drawings were made on a different version of the PDF.
    pub content_changed: bool,
    /// The page where the score's modern notation starts, as the sidecar gave it; not checked
    /// against the page count, which only the app knows. Used only when `versions` is empty: the
    /// app makes it a Chant and a Modern version.
    pub modern_from_page: Option<u32>,
    /// The score's versions, in order: those the sidecar names, or the old page sets as Chant and
    /// Modern. Not checked against the page count either.
    pub versions: Vec<ViewerVersion>,
    /// The score's native notation, line by line, by version; `None` when the library has none.
    pub notes: Option<ViewerNotes>,
    /// The user's notes on bars of the score, by bar. The app shows them over a drawing that
    /// has a bar map ([`LineFile::bars`]).
    pub bar_notes: Vec<ViewerBarNote>,
}

/// A note on one bar of the open score.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct ViewerBarNote {
    /// The bar's number, as the bar map counts it, from 1.
    pub bar: u32,
    /// The note's text.
    pub text: String,
    /// When the text last changed, in unix ms.
    pub modified: i64,
}

/// Where a score's native notation is: PDFs with one line of music per page, each kind drawn at
/// one or more line widths. Each is a library path the sidecar lists; whether the file is there,
/// only opening it tells.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct ViewerNotes {
    /// The drawings each version shows line by line, by the version's place, each narrowest
    /// first. A drawing stands only for the version it was engraved from: with a chant and a
    /// modern drawing, version 1 shows the chant and version 2 the modern; with one drawing,
    /// version 1 shows it. A version past these shows its PDF pages. All pages shows every
    /// version's drawing, one after another; a score without versions shows the first. Empty when there is no drawing.
    pub by_version: Vec<Vec<LineFile>>,
}

/// A drawing of a score's notation at one line width.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct LineFile {
    /// The line width in millimetres; `None` for the one drawing of a library from before
    /// widths, whose lines are about 140 mm wide.
    pub width_mm: Option<u32>,
    /// The library path of the PDF.
    pub path: String,
    /// The library path of the drawing's bar map ([`notae_domain::BarMap`]), when it has one:
    /// where each bar is on each line, for notes on bars.
    pub bars: Option<String>,
    /// The page number ([`crate::overlays::PageOverlay::page`]) that drawings on its first line are
    /// kept under; the lines after it follow. See [`crate::overlays::line_pages`].
    #[uniffi(default = 0)]
    pub first_page: u32,
}

/// A version of a score: its name and its pages, in order.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct ViewerVersion {
    /// Its name, which the app shows and remembers.
    pub name: VersionName,
    /// Its pages.
    pub pages: Vec<PageSpan>,
}

/// A version's name: from the library, or the app's own word for an old page set.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Enum)]
#[serde(tag = "type")]
pub enum VersionName {
    /// The chant pages of a library from before versions.
    Chant,
    /// The modern pages of a library from before versions.
    Modern,
    /// A name the library gives.
    Named {
        /// The name.
        name: String,
    },
}

/// How many versions [`viewer_versions`] makes, without building them for every row.
fn version_count(versions: Option<&[Version]>, sets: Option<&notae_domain::PageSets>) -> u32 {
    match (versions, sets) {
        (Some(versions), _) => count(versions.len()),
        (None, Some(_)) => 2,
        (None, None) => 0,
    }
}

/// The versions the viewer offers of a score: its own, or else its old page sets.
fn viewer_versions(
    versions: Option<&[Version]>,
    sets: Option<&notae_domain::PageSets>,
) -> Vec<ViewerVersion> {
    if let Some(versions) = versions {
        return versions
            .iter()
            .map(|version| ViewerVersion {
                name: VersionName::Named {
                    name: version.name.clone(),
                },
                pages: page_spans(&version.pages),
            })
            .collect();
    }
    sets.map(|sets| {
        vec![
            ViewerVersion {
                name: VersionName::Chant,
                pages: page_spans(&sets.chant),
            },
            ViewerVersion {
                name: VersionName::Modern,
                pages: page_spans(&sets.modern),
            },
        ]
    })
    .unwrap_or_default()
}

/// The files of `notation` for the score whose SHA-256 is `note_key`.
fn viewer_notes(note_key: &str, notation: &Notation) -> ViewerNotes {
    let path = |name: &str| format!("{SIDECAR_NOTATION}/{note_key}/{name}");
    let bar_maps = notation.bar_maps();
    let files = |kind| {
        notation
            .files(kind)
            .into_iter()
            .map(|(width_mm, name)| LineFile {
                width_mm,
                path: path(&name),
                bars: (kind == NotationKind::Modern)
                    .then(|| {
                        bar_maps
                            .iter()
                            .find(|(width, _)| Some(*width) == width_mm)
                            .map(|(_, map)| path(map))
                    })
                    .flatten(),
                first_page: line_pages(kind, width_mm),
            })
            .collect()
    };
    let by_version = [files(NotationKind::Chant), files(NotationKind::Modern)]
        .into_iter()
        .filter(|files: &Vec<LineFile>| !files.is_empty())
        .collect();
    ViewerNotes { by_version }
}

/// A run of 1-based pages, both ends included.
#[derive(Debug, Clone, Copy, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct PageSpan {
    /// The first page.
    pub from: u32,
    /// The last page.
    pub to: u32,
}

fn page_spans(ranges: &PageRanges) -> Vec<PageSpan> {
    ranges
        .iter()
        .map(|&(from, to)| PageSpan { from, to })
        .collect()
}

/// The scrollbar step of a layout that gives none.
const DEFAULT_SCROLLBAR_STEP: u32 = 10;

/// How the open library is divided ([`Layout`]).
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct LibraryLayout {
    /// Score numbers one scrollbar step covers, 1 to 100.
    pub scrollbar_step: u32,
    /// The sections, in order and without overlap.
    pub sections: Vec<LibrarySection>,
    /// Which release of the library this is, `YYYYMMDDnn`; `None` for one built without a number.
    #[uniffi(default = None)]
    pub release: Option<u32>,
}

impl LibraryLayout {
    /// The layout with its section names in English where it gives one, when `english`.
    fn new(layout: &Layout, english: bool) -> Self {
        Self {
            release: layout.release,
            scrollbar_step: layout.scrollbar_step.unwrap_or(DEFAULT_SCROLLBAR_STEP),
            sections: layout
                .sections
                .iter()
                .map(|section| LibrarySection {
                    from: section.from,
                    to: section.to,
                    name: match &section.name_en {
                        Some(name) if english => name.clone(),
                        _ => section.name.clone(),
                    },
                })
                .collect(),
        }
    }
}

/// A named run of score numbers, both ends included.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct LibrarySection {
    /// The first number.
    pub from: u32,
    /// The last number.
    pub to: u32,
    /// The heading.
    pub name: String,
}

/// The saved layout choices.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct LayoutPrefs {
    /// Grid, list or relaxed grid, for every section.
    pub library_view: LibraryView,
    /// How All and a composer's scores are ordered.
    pub score_sort: ScoreSort,
    /// How the Sets section orders its cards ([`Snapshot::set_cards`]).
    pub sets_sort: SetsSort,
    /// Whether the archive among the set cards is folded.
    pub sets_archive_collapsed: bool,
    /// The sidebar is collapsed in portrait.
    pub sidebar_collapsed_portrait: bool,
    /// The sidebar is collapsed in landscape.
    pub sidebar_collapsed_landscape: bool,
    /// Where "Open" shows a score.
    pub open_scores_in: OpenScoresIn,
    /// A stylus has been seen, so a finger moves the page instead of drawing.
    pub stylus_seen: bool,
    /// The viewer's layout.
    pub viewer_layout: ViewerLayout,
    /// Pages side by side in the viewer.
    pub viewer_pages: ViewerPages,
    /// The viewer's scale.
    pub viewer_scale: ViewerScale,
    /// The version the viewer shows; `None` until one is chosen, which shows a score's first.
    pub viewer_version: Option<VersionChoice>,
    /// A score with native notation opens in it, line by line, rather than as its PDF.
    pub native_notation: bool,
    /// The line-by-line view is black on white paper rather than in the app's colours.
    pub white_paper: bool,
    /// A tap on either side of the viewer turns or scrolls the pages.
    pub edge_taps: bool,
    /// How big the line-by-line view draws its notes, in percent of their printed size.
    pub notation_size: u16,
    /// The pen's ARGB colour, the last one chosen.
    pub pen_color: u32,
    /// The highlighter's ARGB colour, the last one chosen.
    pub highlighter_color: u32,
}

/// The new or edit set dialog. The fields are what it opened with, or what the last rejected
/// save held.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct SetDialog {
    /// The set being edited; `None` for a new set.
    pub set_id: Option<String>,
    /// The name.
    pub name: String,
    /// ISO `YYYY-MM-DD`, or `None`.
    pub date: Option<String>,
    /// The set description, or `None`.
    pub notes: Option<String>,
    /// Why the last save was rejected.
    pub error: Option<SetFieldError>,
}

/// The delete confirmation.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct DeleteSetConfirmation {
    /// The set's name.
    pub name: String,
}

/// The metadata editor's fields. They are empty until the score's record has loaded.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct MetadataDraft {
    /// The score's content key.
    pub note_key: String,
    /// The score number, or empty.
    pub number: String,
    /// The title.
    pub title: String,
    /// The composer, or empty.
    pub composer: String,
    /// The tags.
    pub tags: Vec<String>,
    /// Why the last load or save failed.
    pub error: Option<Failure>,
}

/// The "Add to set…" sheet.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct AddToSetSheet {
    /// The score's content key.
    pub note_key: String,
    /// The score's title.
    pub title: String,
    /// Every set, most recently edited when the sheet opened first.
    pub choices: Vec<SetChoice>,
}

/// One set in the sheet ([`crate::ui::SetChoice`]).
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct SetChoice {
    /// The set's id.
    pub id: String,
    /// The set's name.
    pub name: String,
    /// ISO `YYYY-MM-DD`, if the set has a date.
    pub date: Option<String>,
    /// Items in the set.
    pub count: u32,
    /// Pieces among them.
    pub pieces: u32,
    /// Notes among them.
    pub notes: u32,
    /// The set holds the score.
    pub checked: bool,
    /// Thumbnail paths of the set's first pieces, as on its card; `None` is a blank page.
    pub previews: Vec<Option<String>>,
}

/// The add picker over the open set.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Record)]
pub struct AddPicker {
    /// The search text.
    pub query: String,
    /// The hits, or the whole library for a blank query.
    pub rows: Vec<PickerRow>,
    /// Pieces this session added, for "N added at the end of the set".
    pub added: u32,
}

/// Why a PDF could not be opened ([`ViewerError`](crate::pdf_intent::ViewerError)).
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, serde::Deserialize, uniffi::Enum)]
#[serde(tag = "type")]
pub enum PdfOpenError {
    /// The document's URI was not a SAF content URI.
    InvalidContentUri,
    /// No installed app can view a PDF.
    NoCompatibleViewer,
    /// Android refused the launch.
    Platform {
        /// Android's message.
        detail: String,
    },
}

impl From<PdfOpenError> for crate::pdf_intent::ViewerError {
    fn from(error: PdfOpenError) -> Self {
        match error {
            PdfOpenError::InvalidContentUri => Self::InvalidContentUri,
            PdfOpenError::NoCompatibleViewer => Self::NoCompatibleViewer,
            PdfOpenError::Platform { detail } => Self::Platform(detail),
        }
    }
}

impl From<&crate::pdf_intent::ViewerError> for PdfOpenError {
    fn from(error: &crate::pdf_intent::ViewerError) -> Self {
        match error {
            crate::pdf_intent::ViewerError::InvalidContentUri => Self::InvalidContentUri,
            crate::pdf_intent::ViewerError::NoCompatibleViewer => Self::NoCompatibleViewer,
            crate::pdf_intent::ViewerError::Platform(detail) => Self::Platform {
                detail: detail.clone(),
            },
        }
    }
}

/// A count as `u32`; a count past `u32::MAX` shows as `u32::MAX`.
pub(super) fn count(value: usize) -> u32 {
    u32::try_from(value).unwrap_or(u32::MAX)
}

/// The parts of a snapshot the core keeps outside [`UiModel`].
pub(super) struct Extras<'a> {
    pub(super) revision: u64,
    pub(super) set_dialog: Option<&'a SetDialog>,
    pub(super) export: Option<&'a ExportStatus>,
    pub(super) pending_import: Option<&'a ImportFile>,
    pub(super) import_status: Option<&'a ImportStatus>,
    pub(super) details_over_search: bool,
    pub(super) sync: SyncInfo,
}

/// Builds the snapshot of `model`.
pub(super) fn build(model: &UiModel, extras: &Extras<'_>) -> Snapshot {
    let lookup = RowLookup::new(model);
    let state = model.state();
    let on_search = matches!(state.screen(), crate::state::Screen::Search);
    let visible = model.visible_rows();
    let open_set = match model.section() {
        browse::LibrarySection::Set(id) if !on_search => model.sets().get(id),
        _ => None,
    };
    let set_cards = browse::set_cards(
        model.sets(),
        model.ui_prefs().sets_sort,
        &model.ui_prefs().sets_order,
        crate::clock::unix_now(),
    );
    let library_keys = model.library_keys();
    let subtitle = if let Some(set) = open_set {
        let subtitle = browse::set_subtitle(set);
        Subtitle::Set {
            date: subtitle.date,
            pieces: count(subtitle.pieces),
            notes: count(subtitle.notes),
        }
    } else if model.section() == &browse::LibrarySection::Sets {
        Subtitle::Sets {
            count: count(set_cards.len()),
        }
    } else {
        Subtitle::Scores {
            count: count(visible.len()),
        }
    };
    let set_entries = open_set.map_or_else(Vec::new, |set| {
        browse::set_entries(model.search_rows(), set)
            .into_iter()
            .map(|entry| match entry {
                browse::SetEntry::Piece(row) => SetEntry::Piece {
                    row: lookup.row(row),
                },
                browse::SetEntry::Note {
                    position,
                    item_id,
                    text,
                } => SetEntry::Note {
                    position: count(position),
                    item_id,
                    text,
                },
            })
            .collect()
    });
    let status = model.status();
    let prefs = model.ui_prefs();
    let set_has_lines = model
        .viewer_set_id()
        .and_then(|id| model.sets().get(id))
        .is_some_and(|set| {
            browse::set_entries(model.search_rows(), set).iter().any(
                |entry| matches!(entry, browse::SetEntry::Piece(row) if row.notation.is_some()),
            )
        });
    let viewer_of = |row: SearchRow, place: Option<SetPlace>, uri: String| {
        let (overlay, overlay_set_only) = model.viewer_overlay(&row);
        let modern_from_page = row.modern_from_page;
        let versions = viewer_versions(row.versions.as_deref(), row.page_sets.as_ref());
        let notes = row
            .notation
            .as_ref()
            .map(|notation| viewer_notes(&row.note_key, notation));
        let bar_notes = model
            .bar_notes()
            .of(&row.note_key)
            .into_iter()
            .map(|note| ViewerBarNote {
                bar: note.bar,
                text: note.text.clone(),
                modified: note.modified,
            })
            .collect();
        let row = lookup.row(row);
        Viewer {
            uri,
            set_id: model.viewer_set_id().map(str::to_owned),
            set_name: model
                .viewer_set_id()
                .and_then(|id| model.sets().get(id))
                .map(|set| set.name.clone()),
            has_previous: place.as_ref().is_some_and(|place| place.previous.is_some()),
            has_next: place.as_ref().is_some_and(|place| place.next.is_some()),
            set_position: place.map(|place| PositionOf {
                position: count(place.position),
                total: count(place.total),
            }),
            set_has_lines,
            show_hint: model.viewer_hint_due(),
            content_changed: overlay
                .as_ref()
                .is_some_and(|overlay| overlay.content_key != row.note_key),
            overlay,
            overlay_set_only,
            row,
            modern_from_page,
            versions,
            notes,
            bar_notes,
        }
    };
    Snapshot {
        revision: extras.revision,
        screen: screen(model),
        section_key: model.section().key(),
        title: model.section_title().into(),
        subtitle,
        set_notes: open_set.and_then(|set| set.notes.clone()),
        sections: browse::sections(model.search_rows(), &model.section_context())
            .into_iter()
            .map(|section| SectionEntry {
                key: section.key,
                title: section.label.into(),
                count: count(section.count),
            })
            .collect(),
        composers: browse::composers(model.search_rows())
            .into_iter()
            .map(|composer| ComposerEntry {
                key: browse::LibrarySection::Composer(composer.name.clone()).key(),
                name: composer.name,
                count: count(composer.count),
            })
            .collect(),
        rows: visible.into_iter().map(|row| lookup.row(row)).collect(),
        set_entries,
        set_cards: set_cards
            .into_iter()
            .map(|card| {
                let has_drawings = model.set_has_drawings(&card.id);
                SetCard {
                    previews: card
                        .preview_keys
                        .iter()
                        .map(|key| lookup.thumbnail_for(key, !library_keys.contains(key.as_str())))
                        .collect(),
                    id: card.id,
                    name: card.name,
                    date: card.date,
                    count: count(card.count),
                    pieces: count(card.pieces),
                    notes: count(card.notes),
                    edited: card.edited.into(),
                    has_drawings,
                    archived: card.archived,
                }
            })
            .collect(),
        viewer: model
            .viewer_row()
            .zip(model.library_root_handle())
            .map(|(row, uri)| viewer_of(row, model.viewer_place(), uri)),
        viewer_near: model
            .library_root_handle()
            .map(|uri| {
                model
                    .viewer_near()
                    .into_iter()
                    .map(|(row, place)| viewer_of(row, Some(place), uri.clone()))
                    .collect()
            })
            .unwrap_or_default(),
        selection: model.selected_row().map(|row| {
            let neighbours = model.preview_neighbours();
            Selection {
                row: lookup.row(row),
                previous: neighbours.as_ref().and_then(|nav| nav.previous.clone()),
                next: neighbours.as_ref().and_then(|nav| nav.next.clone()),
                position: neighbours.map(|nav| {
                    let place = nav.position_of();
                    PositionOf {
                        position: count(place.position),
                        total: count(place.total),
                    }
                }),
            }
        }),
        details_over_search: extras.details_over_search,
        search: SearchBox {
            query: state.search().query.clone(),
            scope: state.search().scope.into(),
        },
        banner: banner(&status.operation),
        rescan_enabled: model.rescan_enabled(),
        settings: SettingsInfo {
            library_name: match model.storage_kind() {
                StorageStateKindView::Ready { display_name } => Some(display_name),
                _ => None,
            },
            indexed_count: count(status.indexed_count),
            no_text_count: count(status.no_text_count),
            latest_scan: status.latest_rescan.map(Into::into),
            export: extras.export.cloned(),
            import_status: extras.import_status.cloned(),
            last_export: Some(prefs.last_export).filter(|ms| *ms > 0),
        },
        layout: LayoutPrefs {
            library_view: model.library_view(),
            score_sort: prefs.score_sort,
            sets_sort: prefs.sets_sort,
            sets_archive_collapsed: prefs.sets_archive_collapsed,
            sidebar_collapsed_portrait: prefs.sidebar_collapsed_portrait,
            sidebar_collapsed_landscape: prefs.sidebar_collapsed_landscape,
            open_scores_in: prefs.open_scores_in,
            stylus_seen: prefs.stylus_seen,
            viewer_layout: prefs.viewer_layout,
            viewer_pages: prefs.viewer_pages,
            viewer_scale: prefs.viewer_scale,
            viewer_version: prefs.viewer_version.clone(),
            native_notation: prefs.native_notation,
            white_paper: prefs.white_paper,
            edge_taps: prefs.edge_taps,
            notation_size: prefs.notation_size,
            pen_color: prefs.pen_color,
            highlighter_color: prefs.highlighter_color,
        },
        library_layout: model
            .library_layout()
            .map(|layout| LibraryLayout::new(layout, model.names_in_english())),
        library_section: model.library_section(),
        filter_sections: model.filter_sections(),
        filter_composers: model
            .filter_composers()
            .into_iter()
            .map(|composer| ComposerEntry {
                key: browse::LibrarySection::Composer(composer.name.clone()).key(),
                name: composer.name,
                count: count(composer.count),
            })
            .collect(),
        composer_filter: model.composer_filter(),
        reordering: model.reordering(),
        set_dialog: extras.set_dialog.cloned(),
        remove_item: model
            .pending_remove_item()
            .map(|(item_id, title)| RemoveItemConfirmation { item_id, title }),
        delete_set: model
            .pending_delete_set_name()
            .map(|name| DeleteSetConfirmation {
                name: name.to_owned(),
            }),
        metadata_editor: model.metadata_editor().map(|metadata| MetadataDraft {
            note_key: metadata.note_key.clone(),
            number: metadata.id.clone(),
            title: metadata.title.clone(),
            composer: metadata.composer_or_artist.clone(),
            tags: metadata.tags.clone(),
            error: model.metadata_error().cloned(),
        }),
        add_to_set: model.add_to_set_key().map(|key| AddToSetSheet {
            note_key: key.to_owned(),
            title: model.add_to_set_title(),
            choices: model
                .add_to_set_choices()
                .into_iter()
                .map(|choice| SetChoice {
                    // Opened from a search result, the rows are its hits: the library's keys tell
                    // a set's other pieces from ones gone from the library.
                    previews: choice
                        .preview_keys
                        .iter()
                        .map(|key| lookup.thumbnail_for(key, !library_keys.contains(key.as_str())))
                        .collect(),
                    id: choice.id,
                    name: choice.name,
                    date: choice.date,
                    count: count(choice.count),
                    pieces: count(choice.pieces),
                    notes: count(choice.notes),
                    checked: choice.checked,
                })
                .collect(),
        }),
        add_picker: model.add_picker_open().then(|| AddPicker {
            query: model.add_picker_query().to_owned(),
            rows: model
                .add_picker_rows()
                .into_iter()
                .map(|row| PickerRow {
                    thumbnail: lookup.thumbnail_for(&row.note_key, false),
                    ..row
                })
                .collect(),
            added: count(model.add_picker_added_count()),
        }),
        pdf_open_error: model.pdf_launch_error().map(Into::into),
        import_available: model.favorites().is_empty() && model.sets().sets().is_empty(),
        import_confirmation: extras
            .pending_import
            .and_then(|file| import_confirmation(model, file)),
        language: model.ui_prefs().language.clone(),
        sync: extras.sync.clone(),
        show_tour: !prefs.tour_shown
            && !matches!(screen(model), Screen::Loading | Screen::Setup { .. }),
    }
}

/// The confirmation for a read import file. A shared set waits until the library is up with its
/// whole rows ([`shared_set_shown`]).
fn import_confirmation(model: &UiModel, file: &ImportFile) -> Option<ImportConfirmation> {
    match file {
        ImportFile::Backup(backup) => Some(ImportConfirmation {
            sets: count(backup.sets.len()),
            replaced: plan_import(model.sets(), backup).replaced,
            shared: None,
        }),
        ImportFile::Set(shared) => {
            if !shared_set_shown(model) {
                return None;
            }
            let matched = crate::share::match_pieces(shared, model.search_rows());
            let existing = model.sets().get(&shared.set.id);
            Some(ImportConfirmation {
                sets: 1,
                replaced: existing.map(|set| set.name.clone()).into_iter().collect(),
                shared: Some(SharedSetReview {
                    name: shared.set.name.clone(),
                    matched: count(matched.matched),
                    unmatched: matched
                        .unmatched
                        .into_iter()
                        .map(|piece| UnmatchedPiece {
                            number: piece.number,
                            title: piece.title,
                        })
                        .collect(),
                    exists: existing.is_some(),
                }),
            })
        }
    }
}

/// A shared set's review can show: the screen is past Loading and Setup (D12), and the rows are
/// the whole library rather than a search's hits, which it is matched against.
pub(super) fn shared_set_shown(model: &UiModel) -> bool {
    !matches!(screen(model), Screen::Loading | Screen::Setup { .. }) && !model.rows_filtered()
}

/// The storage state decides the setup screens, as in 0.3.0; the controller decides the
/// rest.
fn screen(model: &UiModel) -> Screen {
    if model.startup_presentation() != StartupPresentation::Ready {
        return Screen::Loading;
    }
    let setup = match model.storage_kind() {
        StorageStateKindView::Unconfigured => SetupScreen::Unconfigured,
        StorageStateKindView::PermissionLost(folder) => SetupScreen::PermissionLost { folder },
        StorageStateKindView::Error(error) => SetupScreen::Error {
            error: (&error).into(),
        },
        StorageStateKindView::Ready { .. } => {
            return match model.state().screen() {
                crate::state::Screen::Search => Screen::Search,
                crate::state::Screen::Settings => Screen::Settings,
                crate::state::Screen::Licenses => Screen::Licenses,
                crate::state::Screen::Library | crate::state::Screen::Setup(_) => Screen::Library,
            };
        }
    };
    Screen::Setup { setup }
}

/// What every row looks up, gathered once per snapshot: a snapshot is built on the main thread,
/// and a favorites scan and a file check per row cost too much on a large library.
struct RowLookup<'a> {
    model: &'a UiModel,
    favorites: HashSet<&'a str>,
    /// Score note texts by content key.
    score_notes: HashMap<&'a str, &'a str>,
    thumbnails: HashSet<String>,
}

impl<'a> RowLookup<'a> {
    fn new(model: &'a UiModel) -> Self {
        Self {
            model,
            favorites: model
                .favorites()
                .iter()
                .map(|piece| piece.key.as_str())
                .collect(),
            score_notes: model
                .score_notes()
                .items()
                .iter()
                .map(|note| (note.key.as_str(), note.text.as_str()))
                .collect(),
            thumbnails: model
                .thumbnail_cache()
                .map(ThumbnailCache::rendered_keys)
                .unwrap_or_default(),
        }
    }

    /// The rendered thumbnail's locator for the piece with content `key`.
    fn thumbnail_for(&self, key: &str, missing: bool) -> Option<String> {
        if missing || !self.thumbnails.contains(key) {
            // A missing piece has no PDF, so a thumbnail left from its old content is stale.
            return None;
        }
        self.model
            .thumbnail_cache()
            .and_then(|cache| cache.locator_unchecked(key))
    }

    /// The tags in the app's language: the layout's English name where it gives one.
    fn tags(&self, tags: Vec<String>) -> Vec<String> {
        let Some(layout) = self
            .model
            .library_layout()
            .filter(|_| self.model.names_in_english())
        else {
            return tags;
        };
        tags.into_iter()
            .map(|tag| layout.tags_en.get(&tag).cloned().unwrap_or(tag))
            .collect()
    }

    fn row(&self, row: SearchRow) -> Row {
        let model = self.model;
        let thumbnail = self.thumbnail_for(&row.note_key, row.missing);
        let versions = version_count(row.versions.as_deref(), row.page_sets.as_ref());
        Row {
            versions,
            score_note: self
                .score_notes
                .get(row.note_key.as_str())
                .map(|text| (*text).to_owned()),
            selection_id: browse::row_id(&row).to_owned(),
            favorite: self.favorites.contains(row.note_key.as_str()),
            snippet: row.text_snippet.as_deref().map(|snippet| {
                let (before, hit, after) = split_snippet(snippet);
                Snippet { before, hit, after }
            }),
            thumbnail,
            note_key: row.note_key,
            number: row.id,
            title: row.title,
            composer: row.composer_or_artist,
            tags: self.tags(row.tags),
            status: row.status,
            text_pending: row.text_pending,
            relative_path: row.relative_path,
            title_origin: row.title_origin.into(),
            composer_origin: row.composer_origin.into(),
            just_opened: row.item_id.is_some()
                && row.item_id.as_deref() == model.just_opened_item(),
            item_id: row.item_id,
            position: row.position.map(count),
            missing: row.missing,
            set_note: row.set_note,
        }
    }
}

fn banner(operation: &OperationState) -> Banner {
    let banner = OperationBanner::project(operation);
    Banner {
        message: banner.message.map(|message| match message {
            text::StatusMessage::ScanningLibrary => StatusMessage::ScanningLibrary,
            text::StatusMessage::Indexing { total } => StatusMessage::Indexing {
                total: count(total),
            },
            text::StatusMessage::ReadingText { completed, total } => StatusMessage::ReadingText {
                completed: count(completed),
                total: count(total),
            },
            text::StatusMessage::Finished(summary) => StatusMessage::Finished {
                summary: summary.into(),
            },
            text::StatusMessage::Failed { failure } => StatusMessage::Failed { failure },
        }),
        busy: banner.busy,
        failed: banner.failed,
        fraction: banner.fraction,
        cancel_enabled: banner.cancel_enabled,
        acknowledge_enabled: banner.acknowledge_enabled,
    }
}
