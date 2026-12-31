// The core's JSON, typed by hand: a mirror of the Rust `Snapshot`, `Action`, `Effect` and
// `Backfill` (crates/notae-app-core/src/api). Enums with data are `{ type: … }` objects, unit-only
// enums are bare strings, field names stay snake_case and `Option` is `null`.
// types.test.ts checks the keys against the golden snapshot the Rust tests write.

export type Snapshot = {
  revision: number;
  screen: Screen;
  section_key: string;
  title: SectionTitle;
  subtitle: Subtitle;
  set_notes: string | null;
  sections: SectionEntry[];
  composers: ComposerEntry[];
  rows: Row[];
  set_entries: SetEntry[];
  set_cards: SetCard[];
  selection: Selection | null;
  details_over_search: boolean;
  viewer: Viewer | null;
  viewer_near: Viewer[];
  search: SearchBox;
  banner: Banner;
  rescan_enabled: boolean;
  settings: SettingsInfo;
  layout: LayoutPrefs;
  library_layout: LibraryLayout | null;
  /** Index into `library_layout.sections` that the view is narrowed to. */
  library_section: number | null;
  /** Indexes into `library_layout.sections` the section chip offers: those the view has. */
  filter_sections: number[];
  /** The composers the composer chip offers: those the view has. */
  filter_composers: ComposerEntry[];
  /** The composer the view is narrowed to. */
  composer_filter: string | null;
  reordering: boolean;
  set_dialog: SetDialog | null;
  remove_item: RemoveItemConfirmation | null;
  delete_set: DeleteSetConfirmation | null;
  metadata_editor: MetadataDraft | null;
  add_to_set: AddToSetSheet | null;
  add_picker: AddPicker | null;
  pdf_open_error: PdfOpenError | null;
  import_available: boolean;
  import_confirmation: ImportConfirmation | null;
  /** The app's language: '' follows the system, or 'en' or 'pl'. */
  language: string;
  sync: SyncInfo;
  /** The first-run tour is due: a library is open and the tour was not shown. */
  show_tour: boolean;
};

export type SyncInfo = {
  phase: SyncPhase;
  server: string | null;
  kinds: SyncKinds;
  running: boolean;
  last_success_ms: number | null;
  last_error: SyncError | null;
};

export type SyncPhase = 'Off' | 'Creating' | 'Joining' | 'On' | 'Deleting';

export type SyncKinds = {
  everything: boolean;
  favorites: boolean;
  sets: boolean;
  score_notes: boolean;
  drawings: boolean;
  recent: boolean;
  settings: boolean;
};

export type SyncError =
  | { type: 'BadAddress' }
  | { type: 'BadCode'; detail: string }
  | { type: 'NoChain' }
  | { type: 'Deleted' }
  | { type: 'Unauthorized' }
  | { type: 'Offline'; detail: string }
  | { type: 'Server'; status: number }
  | { type: 'BadResponse' }
  | { type: 'Storage' }
  | { type: 'TooLarge'; records: number };

/** A QR code's modules by row, without its quiet zone; true is dark. */
export type QrMatrix = { size: number; dark: boolean[] };

/** What a Notae sync QR code says. */
export type QrPayload = { server: string; words: string };

export type Screen =
  | { type: 'Loading' }
  | { type: 'Setup'; setup: SetupScreen }
  | { type: 'Library' }
  | { type: 'Search' }
  | { type: 'Settings' }
  | { type: 'Licenses' };

export type SetupScreen =
  | { type: 'Unconfigured' }
  | { type: 'PermissionLost'; folder: string }
  | { type: 'Error'; error: SetupError };

export type SetupError =
  | { type: 'Cancelled' }
  | { type: 'NotADirectory' }
  | { type: 'PermissionLost' }
  | { type: 'PermissionDenied' }
  | { type: 'Other'; detail: string };

export type SectionTitle =
  | { type: 'All' }
  | { type: 'Recent' }
  | { type: 'Favorites' }
  | { type: 'Sets' }
  | { type: 'Composer'; name: string }
  | { type: 'Set'; name: string };

export type Subtitle =
  | { type: 'Scores'; count: number }
  | { type: 'Sets'; count: number }
  | { type: 'Set'; date: string | null; pieces: number; notes: number };

export type SectionEntry = { key: string; title: SectionTitle; count: number };
export type ComposerEntry = { key: string; name: string; count: number };

export type Row = {
  selection_id: string;
  note_key: string;
  number: string | null;
  title: string;
  composer: string | null;
  tags: string[];
  status: RowStatus;
  text_pending: boolean;
  relative_path: string;
  title_origin: Origin;
  composer_origin: Origin;
  snippet: Snippet | null;
  item_id: string | null;
  just_opened: boolean;
  position: number | null;
  missing: boolean;
  favorite: boolean;
  thumbnail: string | null;
  score_note: string | null;
  set_note: string | null;
  versions: number;
};

export type RowStatus =
  | 'Ready'
  | 'TextPending'
  | 'MissingFromLibrary'
  | 'Unreadable'
  | 'InvalidPdf'
  | 'Discovered'
  | 'Indexing'
  | 'Stale'
  | 'IdConflict'
  | 'ImportMismatch';

export type Origin = 'FilenameDerived' | 'PcImported' | 'Manual' | 'Unset';

export type Snippet = { before: string; hit: string; after: string };

export type SetEntry =
  { type: 'Piece'; row: Row } | { type: 'Note'; position: number; item_id: string; text: string };

export type SetCard = {
  id: string;
  name: string;
  date: string | null;
  count: number;
  pieces: number;
  notes: number;
  edited: Edited;
  previews: (string | null)[];
  has_drawings: boolean;
  archived: boolean;
};

export type Edited = { type: 'Today' } | { type: 'Yesterday' } | { type: 'On'; date: string };

export type Selection = {
  row: Row;
  previous: string | null;
  next: string | null;
  position: PositionOf | null;
};

export type PositionOf = { position: number; total: number };

export type SearchBox = { query: string; scope: SearchScope };
export type SearchScope = 'Everything' | 'Titles' | 'Composers' | 'Tags' | 'Text';

export type Banner = {
  message: StatusMessage | null;
  busy: boolean;
  failed: boolean;
  fraction: number | null;
  cancel_enabled: boolean;
  acknowledge_enabled: boolean;
};

export type StatusMessage =
  | { type: 'ScanningLibrary' }
  | { type: 'Indexing'; total: number }
  | { type: 'ReadingText'; completed: number; total: number }
  | { type: 'Finished'; summary: ScanSummary }
  | { type: 'Failed'; failure: Failure };

export type ScanSummary = {
  added: number;
  updated: number;
  moved: number;
  deleted: number;
  conflicts: number;
  failures: number;
  sidecar_ignored: boolean;
  package_problems: number;
};

export type Failure =
  | { type: 'IndexQuery'; index: IndexFailure }
  | { type: 'IndexUpdate'; index: IndexFailure }
  | { type: 'InvalidNoteId'; value: string }
  | { type: 'EmptyTitle' }
  | { type: 'InvalidSha256Digest' }
  | { type: 'InvalidRelativePath'; path: string }
  | { type: 'MissingProvenance' }
  | { type: 'NoteNotFound'; key: string }
  | { type: 'OperationAlreadyInProgress' }
  | { type: 'NoOperationInProgress' }
  | { type: 'RescanNotCancellable' }
  | { type: 'WorkerStopped' }
  | { type: 'WorkerStart'; detail: string }
  | { type: 'LibraryUnreadable'; detail: string }
  | { type: 'LibraryPermissionLost' }
  | { type: 'EnumerationFailed'; detail: string }
  | { type: 'CancellationStateClosed' };

export type IndexFailure =
  | { type: 'Database'; detail: string }
  | { type: 'DuplicateNoteId'; id: number }
  | { type: 'UnsupportedSchemaVersion'; found: number; supported: number }
  | { type: 'IncompleteSchema'; version: number; missing: string }
  | { type: 'UnknownNote'; hash: string };

export type SettingsInfo = {
  library_name: string | null;
  indexed_count: number;
  no_text_count: number;
  latest_scan: ScanSummary | null;
  export: ExportStatus | null;
  import_status: ImportStatus | null;
  /** When sets and favorites were last exported from this device, in unix ms; null when never. */
  last_export: number | null;
};

export type ExportStatus = { type: 'Exported' } | { type: 'Failed'; detail: string };
export type ImportStatus = { type: 'Imported' } | { type: 'Failed'; error: ImportError };
export type ImportError =
  | { type: 'NotNotae' }
  | { type: 'UnsupportedVersion' }
  | { type: 'Invalid' }
  | { type: 'Unreadable'; detail: string };

export type ImportConfirmation = {
  sets: number;
  replaced: string[];
  shared: SharedSetReview | null;
};
export type SharedSetReview = {
  name: string;
  matched: number;
  unmatched: UnmatchedPiece[];
  exists: boolean;
};
export type UnmatchedPiece = { number: string | null; title: string };

export type RemoveItemConfirmation = { item_id: string; title: string };
export type DeleteSetConfirmation = { name: string };

export type Viewer = {
  uri: string;
  row: Row;
  set_id: string | null;
  set_name: string | null;
  has_previous: boolean;
  has_next: boolean;
  set_position: PositionOf | null;
  /** A piece of that set has native notation. The Android app sizes the pieces without any like it. */
  set_has_lines: boolean;
  show_hint: boolean;
  overlay: Overlay | null;
  overlay_set_only: boolean;
  content_changed: boolean;
  modern_from_page: number | null;
  versions: ViewerVersion[];
  notes: ViewerNotes | null;
  /** The user's notes on bars of the score, by bar. */
  bar_notes: ViewerBarNote[];
};

/**
 * The score's native notation, PDFs with one line of music per page, drawn at one or more line
 * widths, narrowest first: the drawings each version shows, by its place. With chant and modern
 * drawings version 1 shows the chant and version 2 the modern; with one, version 1 only. A version
 * past these shows its pages; the first also stands for the whole score and All pages.
 */
export type ViewerNotes = { by_version: LineFile[][] };
/**
 * A drawing at one line width; `width_mm` is null for a library from before widths. `bars` is the library path of its
 * bar map, when it has one.
 */
export type LineFile = {
  width_mm: number | null;
  path: string;
  bars: string | null;
  /** The page number drawings on its first line are kept under; the lines after it follow. */
  first_page: number;
};
/** A note on one bar of the open score: the bar's number, its text and when it last changed (unix ms). */
export type ViewerBarNote = { bar: number; text: string; modified: number };
/** A version of a score: its name and its pages, in order. */
export type ViewerVersion = { name: VersionName; pages: PageSpan[] };
/** A version's name: the library's, or the app's own word for an old page set. */
export type VersionName = { type: 'Chant' } | { type: 'Modern' } | { type: 'Named'; name: string };

export type PageSpan = { from: number; to: number };

/** `modified` (unix ms) is stamped by the core when it saves the drawings; the UI may leave it out. */
export type Overlay = { content_key: string; pages: PageOverlay[]; modified?: number };
export type PageOverlay = { page: number; strokes: Stroke[]; texts: TextBox[] };
export type Stroke = {
  tool: 'pen' | 'highlighter';
  color: number;
  width: number;
  points: number[];
};
export type TextBox = { x: number; y: number; text: string; size: number };

export type LayoutPrefs = {
  library_view: LibraryView;
  score_sort: ScoreSort;
  sets_sort: SetsSort;
  sets_archive_collapsed: boolean;
  sidebar_collapsed_portrait: boolean;
  sidebar_collapsed_landscape: boolean;
  open_scores_in: OpenScoresIn;
  stylus_seen: boolean;
  viewer_layout: ViewerLayout;
  viewer_pages: ViewerPages;
  viewer_scale: ViewerScale;
  viewer_version: VersionChoice | null;
  native_notation: boolean;
  white_paper: boolean;
  /** A tap on either side of the viewer turns or scrolls the pages. */
  edge_taps: boolean;
  /** How big the line-by-line view draws its notes, in percent of their printed size. */
  notation_size: number;
  /** The pens' ARGB colours, the last ones chosen. */
  pen_color: number;
  highlighter_color: number;
};

/** `release` is `YYYYMMDDnn`, null for a library built without a number. */
export type LibraryLayout = {
  release: number | null;
  scrollbar_step: number;
  sections: LibrarySection[];
};
export type LibrarySection = { from: number; to: number; name: string };

/** `Relaxed` (whole pages) is drawn as the grid on the web for now. */
export type LibraryView = 'Grid' | 'List' | 'Relaxed';
export type ScoreSort = 'Number' | 'Title';
export type SetsSort = 'Edited' | 'Name' | 'Date' | 'Custom';
export type OpenScoresIn = 'Notae' | 'SystemApp';
export type ViewerLayout = 'Auto' | 'Pages' | 'Scroll';
export type ViewerPages = 'Auto' | 'One' | 'Two';
/** The version the viewer shows of every score, by its name. */
export type VersionChoice = { type: 'All' } | { type: 'Named'; name: string };
export type ViewerScale =
  | { type: 'Auto' }
  | { type: 'FitPage' }
  | { type: 'FitWidth' }
  | { type: 'FitHeight' }
  | { type: 'Percent'; value: number };

export type SetDialog = {
  set_id: string | null;
  name: string;
  date: string | null;
  notes: string | null;
  error: SetFieldError | null;
};
export type SetFieldError = 'EmptyName' | 'InvalidDate';

export type MetadataDraft = {
  note_key: string;
  number: string;
  title: string;
  composer: string;
  tags: string[];
  error: Failure | null;
};

export type AddToSetSheet = { note_key: string; title: string; choices: SetChoice[] };
export type SetChoice = {
  id: string;
  name: string;
  date: string | null;
  count: number;
  pieces: number;
  notes: number;
  checked: boolean;
  previews: (string | null)[];
};

export type AddPicker = { query: string; rows: PickerRow[]; added: number };
export type PickerRow = {
  note_key: string;
  title: string;
  number: string | null;
  composer: string | null;
  in_set: boolean;
  added: boolean;
  thumbnail: string | null;
};

export type PdfOpenError =
  | { type: 'InvalidContentUri' }
  | { type: 'NoCompatibleViewer' }
  | { type: 'Platform'; detail: string };

export type Action =
  | { type: 'PickLibraryRoot' }
  | { type: 'Rescan' }
  | { type: 'CancelRescan' }
  | { type: 'AcknowledgeOperation' }
  | { type: 'SelectSection'; key: string }
  | { type: 'OpenSearch' }
  | { type: 'SearchChanged'; query: string }
  | { type: 'SearchScopeChanged'; scope: SearchScope }
  | { type: 'VoiceSearch' }
  | { type: 'CloseSearch' }
  | { type: 'SearchResultChosen'; note_key: string }
  | { type: 'EditMetadata'; note_key: string }
  | {
      type: 'SaveMetadata';
      note_key: string;
      number: string;
      title: string;
      composer: string;
      tags: string;
    }
  | { type: 'CancelMetadata' }
  | { type: 'SetLibraryView'; view: LibraryView }
  | { type: 'SetScoreSort'; sort: ScoreSort }
  | { type: 'SetSetsSort'; sort: SetsSort }
  | { type: 'SetSetsArchiveCollapsed'; collapsed: boolean }
  | { type: 'SelectLibrarySection'; index: number | null }
  | { type: 'SelectComposerFilter'; name: string | null }
  | { type: 'SetOpenScoresIn'; choice: OpenScoresIn }
  | { type: 'SetViewerLook'; layout: ViewerLayout; pages: ViewerPages; scale: ViewerScale }
  | { type: 'SetViewerVersion'; choice: VersionChoice }
  | { type: 'SetNativeNotation'; on: boolean }
  | { type: 'SetWhitePaper'; on: boolean }
  | { type: 'SetEdgeTaps'; on: boolean }
  | { type: 'SetNotationSize'; percent: number }
  | { type: 'SetDrawColor'; tool: Stroke['tool']; color: number }
  /** `chosen`: the user picked it (a change to sync); otherwise the app reports what it uses. */
  | { type: 'SetLanguage'; tag: string; chosen: boolean }
  /** The browser's language, reported while the setting follows it; names of the library show in English unless Polish. */
  | { type: 'SetSystemLanguage'; tag: string }
  | { type: 'StylusSeen' }
  | { type: 'TourFinished' }
  | { type: 'ShowTour' }
  | { type: 'CloseViewer' }
  | { type: 'ViewerPrevious' }
  | { type: 'ViewerNext' }
  | { type: 'ViewerShow'; item_id: string }
  | { type: 'ViewerHintSeen' }
  | { type: 'SaveOverlay'; set_id: string; item_id: string; overlay: Overlay }
  | { type: 'SaveScoreOverlay'; note_key: string; overlay: Overlay }
  | { type: 'SetOverlaySetOnly'; set_id: string; item_id: string; set_only: boolean }
  | { type: 'SetCompactWindow'; compact: boolean }
  | { type: 'SetSidebarCollapsed'; portrait: boolean; collapsed: boolean }
  | { type: 'SelectScore'; selection_id: string }
  | { type: 'ClearSelection' }
  | { type: 'ToggleFavorite'; note_key: string }
  | { type: 'SaveScoreNote'; note_key: string; text: string }
  | { type: 'SaveBarNote'; note_key: string; bar: number; text: string }
  | { type: 'DeleteBarNote'; note_key: string; bar: number }
  | { type: 'OpenPdf'; relative_path: string; note_key: string; item_id: string | null }
  | { type: 'OpenSettings' }
  | { type: 'CloseSettings' }
  | { type: 'ExportSets' }
  | { type: 'OpenLicenses' }
  | { type: 'CloseLicenses' }
  | { type: 'OpenPrivacyPolicy' }
  | { type: 'ImportRequested' }
  | { type: 'ImportConfirmed' }
  | { type: 'ImportKeepBoth' }
  | { type: 'ImportCancelled' }
  | { type: 'NewSet' }
  | { type: 'ArchiveSet'; set_id: string; archived: boolean }
  | { type: 'MoveSet'; set_id: string; delta: number }
  | { type: 'MoveSetTo'; set_id: string; index: number }
  | { type: 'OpenSet'; set_id: string }
  | { type: 'EditSet'; set_id: string }
  | { type: 'SaveSetDialog'; name: string; date: string | null; notes: string | null }
  | { type: 'CancelSetDialog' }
  | { type: 'DeleteSet'; set_id: string }
  | { type: 'ConfirmDeleteSet' }
  | { type: 'CancelDeleteSet' }
  | { type: 'AddToSet'; note_key: string }
  | { type: 'ToggleSetMembership'; set_id: string; note_key: string }
  | { type: 'AddToSetNewSet' }
  | { type: 'CloseAddToSet' }
  | { type: 'AddScoresToSet'; set_id: string; note_keys: string[] }
  | { type: 'SortSet'; set_id: string; by: ScoreSort }
  | { type: 'ShareScores'; note_keys: string[] }
  | { type: 'RemoveSetItem'; item_id: string }
  | { type: 'ConfirmRemoveSetItem' }
  | { type: 'CancelRemoveSetItem' }
  | { type: 'OpenAddPicker' }
  | { type: 'AddPickerSearch'; query: string }
  | { type: 'ToggleAddPickerPiece'; note_key: string }
  | { type: 'CloseAddPicker' }
  | { type: 'ReorderStarted' }
  | { type: 'ReorderFinished' }
  | { type: 'MoveSetItem'; item_id: string; delta: number }
  | { type: 'MoveSetItemTo'; item_id: string; index: number }
  | { type: 'AddNote'; text: string }
  | { type: 'EditNote'; item_id: string; text: string }
  | { type: 'SaveSetNote'; item_id: string; text: string }
  | { type: 'ShareSet'; set_id: string; with_notes: boolean; with_drawings: boolean };

export type Effect =
  | { type: 'PickLibraryRoot'; initial_uri: string | null }
  | {
      type: 'OpenPdf';
      uri: string;
      relative_path: string;
      note_key: string;
      item_id: string | null;
    }
  | { type: 'StartVoiceSearch' }
  | { type: 'OpenUrl'; url: string }
  | { type: 'WriteExport'; suggested_name: string; json: string }
  | { type: 'PickImportFile' }
  | { type: 'ShareSet'; file_name: string; json: string; text: string }
  | { type: 'ShareScores'; uri: string; relative_paths: string[] }
  | { type: 'SyncSoon' }
  | { type: 'StoreSyncSecret'; server: string; seed_hex: string }
  | { type: 'ForgetSyncSecret' }
  | { type: 'ApplyLanguage'; tag: string };

export type Backfill = {
  note_key: string;
  relative_path: string;
  needs_text: boolean;
  needs_thumbnail: boolean;
};

/** One item of `WebCore.take_outbox()`. */
export type Outgoing =
  { type: 'snapshot'; snapshot: Snapshot } | { type: 'effect'; effect: Effect };

export const SNAPSHOT_KEYS = [
  'revision',
  'screen',
  'section_key',
  'title',
  'subtitle',
  'set_notes',
  'sections',
  'composers',
  'rows',
  'set_entries',
  'set_cards',
  'selection',
  'details_over_search',
  'viewer',
  'viewer_near',
  'search',
  'banner',
  'rescan_enabled',
  'settings',
  'layout',
  'library_layout',
  'library_section',
  'filter_sections',
  'filter_composers',
  'composer_filter',
  'reordering',
  'set_dialog',
  'remove_item',
  'delete_set',
  'metadata_editor',
  'add_to_set',
  'add_picker',
  'pdf_open_error',
  'import_available',
  'import_confirmation',
  'language',
  'sync',
  'show_tour',
] as const satisfies readonly (keyof Snapshot)[];

export const ROW_KEYS = [
  'selection_id',
  'note_key',
  'number',
  'title',
  'composer',
  'tags',
  'status',
  'text_pending',
  'relative_path',
  'title_origin',
  'composer_origin',
  'snippet',
  'item_id',
  'just_opened',
  'position',
  'missing',
  'favorite',
  'thumbnail',
  'score_note',
  'set_note',
  'versions',
] as const satisfies readonly (keyof Row)[];

// Fails to compile when a key of the type is missing from its list.
type Covers<List extends readonly unknown[], T> =
  Exclude<keyof T, List[number]> extends never ? true : never;
const snapshotKeysCovered: Covers<typeof SNAPSHOT_KEYS, Snapshot> = true;
const rowKeysCovered: Covers<typeof ROW_KEYS, Row> = true;
void snapshotKeysCovered;
void rowKeysCovered;
