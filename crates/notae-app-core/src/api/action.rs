//! What the user did, as the Kotlin app reports it through [`NotaeCore::dispatch`].
//!
//! One variant per callback 0.3.0 wired (its `android_main.rs` and its `wire_sets`). The deferred
//! sets features add their variants with their tasks.
//!
//! [`NotaeCore::dispatch`]: super::NotaeCore::dispatch

use crate::api::snapshot::SearchScope;
use crate::overlays::{Overlay, Tool};
use crate::ui_prefs::{
    LibraryView, OpenScoresIn, ScoreSort, SetsSort, VersionChoice, ViewerLayout, ViewerPages,
    ViewerScale,
};

/// One user action.
#[derive(Debug, Clone, PartialEq, serde::Deserialize, uniffi::Enum)]
#[serde(tag = "type")]
pub enum Action {
    /// "Choose score folder", "Reconnect folder" or Settings' "Change": asks Kotlin for the
    /// folder picker ([`Effect::PickLibraryRoot`](super::Effect::PickLibraryRoot)), starting at the
    /// open or saved folder.
    PickLibraryRoot,
    /// "Scan library".
    Rescan,
    /// The banner's Cancel.
    CancelRescan,
    /// The banner's Dismiss.
    AcknowledgeOperation,
    /// A side-panel row or chip, by [`SectionEntry::key`](super::SectionEntry::key) or
    /// [`ComposerEntry::key`](super::ComposerEntry::key).
    SelectSection {
        /// The section's key.
        key: String,
    },
    /// The search icon or Ctrl K. On a chosen result's details, it goes back to the Search under
    /// them.
    OpenSearch,
    /// The search text changed.
    SearchChanged {
        /// The whole text after the edit.
        query: String,
    },
    /// A scope chip.
    SearchScopeChanged {
        /// The chosen scope.
        scope: SearchScope,
    },
    /// The microphone: asks Kotlin for the recognizer
    /// ([`Effect::StartVoiceSearch`](super::Effect::StartVoiceSearch)). The spoken phrase
    /// comes back as [`Action::SearchChanged`].
    VoiceSearch,
    /// The search screen's back arrow.
    CloseSearch,
    /// A search result: opens its details over Search, which Back returns to with the query,
    /// scope and results kept.
    SearchResultChosen {
        /// The result's content key.
        note_key: String,
    },
    /// "Edit details".
    EditMetadata {
        /// The score's content key.
        note_key: String,
    },
    /// The metadata editor's "Save details".
    SaveMetadata {
        /// The score's content key.
        note_key: String,
        /// The score number field; empty removes the number.
        number: String,
        /// The title field.
        title: String,
        /// The composer field; empty removes the composer.
        composer: String,
        /// The tags field as typed: split on commas, trimmed, empty tags dropped.
        tags: String,
    },
    /// The metadata editor's Cancel or close.
    CancelMetadata,
    /// The layout button or Settings' Layout.
    SetLibraryView {
        /// The chosen layout.
        view: LibraryView,
    },
    /// The sort chip of All and a composer's scores.
    SetScoreSort {
        /// By number or by title.
        sort: ScoreSort,
    },
    /// The sort chip of Sets.
    SetSetsSort {
        /// Recently edited, by name or by date.
        sort: SetsSort,
    },
    /// The archive's header among the set cards: folds or unfolds it.
    SetSetsArchiveCollapsed {
        /// Folded.
        collapsed: bool,
    },
    /// The section chip of All, a composer's scores, Recent and Favorites.
    SelectLibrarySection {
        /// Index into [`LibraryLayout::sections`](super::LibraryLayout::sections); `None` shows
        /// every score.
        index: Option<u32>,
    },
    /// The composer chip: on Recent and Favorites it narrows the view to the scores naming
    /// `name`; elsewhere it opens that composer's scores. `None` shows every score.
    SelectComposerFilter {
        /// A composer's name, as [`Snapshot::filter_composers`](super::Snapshot::filter_composers)
        /// lists it.
        name: Option<String>,
    },
    /// Settings' "Open scores in".
    SetOpenScoresIn {
        /// Notae's viewer or the system app.
        choice: OpenScoresIn,
    },
    /// The viewer's View menu: layout, pages side by side and scale.
    SetViewerLook {
        /// Turned pages or a scroll.
        layout: ViewerLayout,
        /// One or two pages side by side.
        pages: ViewerPages,
        /// Fit or a percentage.
        scale: ViewerScale,
    },
    /// The viewer's Version group: the version to show of every score, by its name.
    SetViewerVersion {
        /// The version, or every page.
        choice: VersionChoice,
    },
    /// The Settings switch "Native notation": scores with native notation open in it.
    SetNativeNotation {
        /// On or off.
        on: bool,
    },
    /// The View menu's switch "White background": the line-by-line view is black on white paper.
    SetWhitePaper {
        /// On or off.
        on: bool,
    },
    /// The Settings switch "Tap the sides to turn": a tap on either side of the viewer turns or
    /// scrolls the pages.
    SetEdgeTaps {
        /// On or off.
        on: bool,
    },
    /// The View menu's "Notation size" stepper: the line-by-line view's notes at about `percent`
    /// of their printed size. Outside 10–500 it is ignored.
    SetNotationSize {
        /// Percent of the printed size.
        percent: u16,
    },
    /// A colour chosen on the drawing toolbar: new lines of `tool` are drawn in it.
    SetDrawColor {
        /// Pen or highlighter.
        tool: Tool,
        /// ARGB colour.
        color: u32,
    },
    /// The language: picked in Settings (`chosen`), or reported by the app at startup as the one
    /// it already uses (not `chosen`, so it is not a change to sync).
    SetLanguage {
        /// A locale tag: `""` follows the system, `en`, `pl`; another language follows the system.
        tag: String,
        /// The user picked it.
        chosen: bool,
    },
    /// The language the system gives the app, reported at startup and whenever it changes. It
    /// only matters while the language is `""` (follow the system): the library's section and tag
    /// names show in English unless it is Polish. Not saved.
    SetSystemLanguage {
        /// A locale tag such as `en`, `pl-PL` or `de`.
        tag: String,
    },
    /// The viewer saw a stylus for the first time.
    StylusSeen,
    /// The first-run tour was finished or skipped; it does not show again.
    TourFinished,
    /// Settings › About › "Show the tour".
    ShowTour,
    /// The viewer's Back button, or Escape on the viewer.
    CloseViewer,
    /// The viewer's "Previous piece" in a set.
    ViewerPrevious,
    /// The viewer's "Next piece" in a set.
    ViewerNext,
    /// The viewer scrolled to another piece of its set.
    ViewerShow {
        /// The set item now on screen.
        item_id: String,
    },
    /// The viewer's "Scores now open in Notae" hint was dismissed.
    ViewerHintSeen,
    /// Drawing ended, or the viewer moved on or closed, with changed drawings on a set item.
    SaveOverlay {
        /// The set.
        set_id: String,
        /// The set item drawn on.
        item_id: String,
        /// Every drawing on the item, which keeps it "In this set only"; an empty overlay
        /// keeps it so with no marks.
        overlay: Overlay,
    },
    /// Drawing ended, or the viewer moved on or closed, with changed marks on a score (drawn
    /// outside a set, or in a set without "In this set only").
    SaveScoreOverlay {
        /// The score's content key.
        note_key: String,
        /// Every mark on the score; an empty overlay deletes them.
        overlay: Overlay,
    },
    /// The drawing toolbar's "In this set only" on a set item: on copies the score's marks to
    /// the item (none when the score has none; it stays set-only either way, so later strokes
    /// go to [`Action::SaveOverlay`]); off deletes the item's own marks (the app confirms first).
    SetOverlaySetOnly {
        /// The set.
        set_id: String,
        /// The set item.
        item_id: String,
        /// Whether the item keeps marks of its own.
        set_only: bool,
    },
    /// The window is now under 600 dp wide (`compact`) or not; the library's default layout
    /// follows it until one is chosen.
    SetCompactWindow {
        /// Whether the window is under 600 dp wide.
        compact: bool,
    },
    /// "Hide sidebar" / "Show sidebar".
    SetSidebarCollapsed {
        /// Whether the window is in portrait.
        portrait: bool,
        /// Whether the sidebar is now collapsed.
        collapsed: bool,
    },
    /// Opens the details screen on a row, or moves it to a neighbour.
    SelectScore {
        /// The row's [`Row::selection_id`](super::Row::selection_id).
        selection_id: String,
    },
    /// The details screen's back arrow.
    ClearSelection,
    /// The star.
    ToggleFavorite {
        /// The score's content key.
        note_key: String,
    },
    /// The details screen's "Save note": stores the score note; blank text clears it.
    SaveScoreNote {
        /// The score's content key.
        note_key: String,
        /// The note field.
        text: String,
    },
    /// Line by line's note sheet, "Save": stores the note on a bar of a score; blank text
    /// removes it.
    SaveBarNote {
        /// The score's content key.
        note_key: String,
        /// The bar's number, as the drawing's bar map counts it.
        bar: u32,
        /// The note field.
        text: String,
    },
    /// A bar note's "Delete".
    DeleteBarNote {
        /// The score's content key.
        note_key: String,
        /// The bar's number.
        bar: u32,
    },
    /// A tap on a score, or "Open score": asks Kotlin to open the PDF
    /// ([`Effect::OpenPdf`](super::Effect::OpenPdf)).
    OpenPdf {
        /// The row's [`Row::relative_path`](super::Row::relative_path).
        relative_path: String,
        /// The score's content key.
        note_key: String,
        /// The set item, when the score was opened inside a set.
        item_id: Option<String>,
    },
    /// Settings.
    OpenSettings,
    /// Settings' back arrow.
    CloseSettings,
    /// "Export sets": hands Kotlin the file to save
    /// ([`Effect::WriteExport`](super::Effect::WriteExport)).
    ExportSets,
    /// "Open-source licenses" in Settings.
    OpenLicenses,
    /// The licenses screen's back arrow: returns to Settings.
    CloseLicenses,
    /// "Privacy policy" in Settings: asks Kotlin to open the policy in the browser
    /// ([`Effect::OpenUrl`](super::Effect::OpenUrl) with [`PRIVACY_POLICY_URL`](super::PRIVACY_POLICY_URL)).
    OpenPrivacyPolicy,
    /// "Import sets" in Settings, or "Import from a previous Notae" on the setup screen: asks
    /// Kotlin for a file ([`Effect::PickImportFile`](super::Effect::PickImportFile)).
    ImportRequested,
    /// The import confirmation's "Import": adds the file's sets, replaces those with the same
    /// id and merges its favorites. For a shared set, "Import" or "Replace": adds it, or replaces
    /// the set with its id.
    ImportConfirmed,
    /// A shared set review's "Keep both": adds the set beside the one with its id, under a new id
    /// and the name `<name> (2)`.
    ImportKeepBoth,
    /// The import confirmation's "Cancel": nothing changes.
    ImportCancelled,
    /// "New set": opens the empty set dialog.
    NewSet,
    /// A set card or row: opens the set.
    OpenSet {
        /// The set's id.
        set_id: String,
    },
    /// "Edit set": opens the set dialog filled from the set.
    EditSet {
        /// The set's id.
        set_id: String,
    },
    /// The set dialog's "Save set".
    SaveSetDialog {
        /// The name field.
        name: String,
        /// The ISO `YYYY-MM-DD` date, or `None` for no date.
        date: Option<String>,
        /// The description field, or `None` for no description.
        notes: Option<String>,
    },
    /// The set dialog's Cancel.
    CancelSetDialog,
    /// "Delete set": asks for confirmation.
    DeleteSet {
        /// The set's id.
        set_id: String,
    },
    /// A set's Archive, or Unarchive.
    ArchiveSet {
        /// The set's id.
        set_id: String,
        /// Into the archive, or back among the others.
        archived: bool,
    },
    /// Moves a set card some places within its group (the archived sets, or the others). The order
    /// on show becomes the user's own ([`SetsSort::Custom`]).
    MoveSet {
        /// The set's id.
        set_id: String,
        /// Places to move; clamped to the group.
        delta: i32,
    },
    /// A drag dropped a set card.
    MoveSetTo {
        /// The set's id.
        set_id: String,
        /// Its zero-based place within its group after the move; clamped to the group.
        index: u32,
    },
    /// The confirmation's Delete.
    ConfirmDeleteSet,
    /// The confirmation's Cancel.
    CancelDeleteSet,
    /// "Add to set…": opens the checklist for a score.
    AddToSet {
        /// The score's content key.
        note_key: String,
    },
    /// A checklist row: adds the score to the set, or removes its last copy.
    ToggleSetMembership {
        /// The set's id.
        set_id: String,
        /// The score's content key.
        note_key: String,
    },
    /// The checklist's "New set": closes it and opens the set dialog for a set holding the
    /// score.
    AddToSetNewSet,
    /// Closes the checklist.
    CloseAddToSet,
    /// The selection bar's Add to set: appends each score the set does not hold yet, in order.
    AddScoresToSet {
        /// The set's id.
        set_id: String,
        /// The scores' content keys.
        note_keys: Vec<String>,
    },
    /// The set menu's Sort: reorders the set's items once, by number or by title.
    SortSet {
        /// The set's id.
        set_id: String,
        /// By number or by title.
        by: ScoreSort,
    },
    /// The selection bar's Share: sends the scores' PDFs through the share sheet
    /// ([`Effect::ShareScores`](super::Effect::ShareScores)).
    ShareScores {
        /// The scores' content keys.
        note_keys: Vec<String>,
    },
    /// "Remove from set", in the open set.
    RemoveSetItem {
        /// The set item's id.
        item_id: String,
    },
    /// "Remove" in the question about a piece with drawings.
    ConfirmRemoveSetItem,
    /// "Cancel" in that question.
    CancelRemoveSetItem,
    /// The set header's Add: opens the add picker.
    OpenAddPicker,
    /// The picker's search text changed.
    AddPickerSearch {
        /// The whole text after the edit.
        query: String,
    },
    /// A picker row's add button.
    ToggleAddPickerPiece {
        /// The score's content key.
        note_key: String,
    },
    /// The picker's Done.
    CloseAddPicker,
    /// The set header's Reorder: shows the open set as a list with move controls.
    ReorderStarted,
    /// Reorder mode's Done: back to the layout the owner chose.
    ReorderFinished,
    /// A row's up (`-1`) or down (`1`) button in reorder mode.
    MoveSetItem {
        /// The set item's id.
        item_id: String,
        /// Places to move; clamped to the set.
        delta: i32,
    },
    /// A drag dropped a row in reorder mode.
    MoveSetItemTo {
        /// The set item's id.
        item_id: String,
        /// Its zero-based place among all the set's items after the move; clamped to the set.
        index: u32,
    },
    /// The add picker's "Add note": appends a text note to the open set and closes the picker.
    /// Blank text is ignored; the text is stored trimmed.
    AddNote {
        /// The note field.
        text: String,
    },
    /// The note editor's "Save note": replaces a note's text in the open set. Blank text is
    /// ignored; the text is stored trimmed.
    EditNote {
        /// The note's set item id.
        item_id: String,
        /// The note field.
        text: String,
    },
    /// The piece's "Save set note": stores the set note on one piece of the open set; blank
    /// text clears it.
    SaveSetNote {
        /// The piece's set item id.
        item_id: String,
        /// The note field.
        text: String,
    },
    /// "Share" on a set: hands Kotlin the set file and text list to send
    /// ([`Effect::ShareSet`](super::Effect::ShareSet)). An unknown set does nothing.
    ShareSet {
        /// The set's id.
        set_id: String,
        /// Whether the set notes go with it.
        with_notes: bool,
        /// Whether the drawings go with it ("Include drawings").
        with_drawings: bool,
    },
}
