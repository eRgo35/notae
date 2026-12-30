//! Private UI preferences: library layout, per-orientation sidebar visibility, the library
//! section and details score on display, and the language. Android applies the language through
//! AppCompat and reports it here; the core keeps it so sync can carry it.
//!
//! Stored as `key=value` lines next to the recent list, using the same
//! temporary-file-and-rename write as [`crate::recent`].

#![forbid(unsafe_code)]

use std::io;

use crate::store_file::StoreFile;

/// How the library lists scores. Applies to every section.
#[derive(
    Debug, Clone, Copy, Default, PartialEq, Eq, serde::Serialize, serde::Deserialize, uniffi::Enum,
)]
pub enum LibraryView {
    /// Thumbnail cards showing the top of each first page: the Normal layout.
    #[default]
    Grid,
    /// Dense rows with small covers: the Compact layout.
    List,
    /// Thumbnail cards showing whole first pages.
    Relaxed,
}

impl LibraryView {
    fn key(self) -> &'static str {
        match self {
            Self::Grid => "grid",
            Self::List => "list",
            Self::Relaxed => "relaxed",
        }
    }

    fn from_key(key: &str) -> Option<Self> {
        match key {
            "grid" => Some(Self::Grid),
            "list" => Some(Self::List),
            "relaxed" => Some(Self::Relaxed),
            _ => None,
        }
    }
}

/// How the Sets section orders its set cards.
#[derive(
    Debug, Clone, Copy, Default, PartialEq, Eq, serde::Serialize, serde::Deserialize, uniffi::Enum,
)]
pub enum SetsSort {
    /// Most recently edited first.
    #[default]
    Edited,
    /// By name, ignoring case.
    Name,
    /// By the set's date, newest first; sets without a date last.
    Date,
    /// The order the user dragged them into ([`UiPrefs::sets_order`]).
    Custom,
}

impl SetsSort {
    fn key(self) -> &'static str {
        match self {
            Self::Edited => "edited",
            Self::Name => "name",
            Self::Date => "date",
            Self::Custom => "custom",
        }
    }

    fn from_key(key: &str) -> Option<Self> {
        match key {
            "edited" => Some(Self::Edited),
            "name" => Some(Self::Name),
            "date" => Some(Self::Date),
            "custom" => Some(Self::Custom),
            _ => None,
        }
    }
}

/// How All and a composer's scores are ordered.
#[derive(
    Debug, Clone, Copy, Default, PartialEq, Eq, serde::Serialize, serde::Deserialize, uniffi::Enum,
)]
pub enum ScoreSort {
    /// By the library's sections, then by number.
    #[default]
    Number,
    /// By title, ignoring case and the sections.
    Title,
}

impl ScoreSort {
    fn key(self) -> &'static str {
        match self {
            Self::Number => "number",
            Self::Title => "title",
        }
    }

    fn from_key(key: &str) -> Option<Self> {
        match key {
            "number" => Some(Self::Number),
            "title" => Some(Self::Title),
            _ => None,
        }
    }
}

/// Where "Open" shows a score.
#[derive(
    Debug, Clone, Copy, Default, PartialEq, Eq, serde::Serialize, serde::Deserialize, uniffi::Enum,
)]
pub enum OpenScoresIn {
    /// Notae's own viewer.
    #[default]
    Notae,
    /// The system's default PDF app, as before 0.8.0.
    SystemApp,
}

impl OpenScoresIn {
    fn key(self) -> &'static str {
        match self {
            Self::Notae => "notae",
            Self::SystemApp => "system",
        }
    }

    fn from_key(key: &str) -> Option<Self> {
        match key {
            "notae" => Some(Self::Notae),
            "system" => Some(Self::SystemApp),
            _ => None,
        }
    }
}

/// How the viewer lays pages out; `Auto` chooses from the window.
#[derive(
    Debug, Clone, Copy, Default, PartialEq, Eq, serde::Serialize, serde::Deserialize, uniffi::Enum,
)]
pub enum ViewerLayout {
    /// From the window: scrolled on a short window, else turned.
    #[default]
    Auto,
    /// One spread at a time, turned.
    Pages,
    /// Pages one under another, scrolled.
    Scroll,
}

impl ViewerLayout {
    fn key(self) -> &'static str {
        match self {
            Self::Auto => "auto",
            Self::Pages => "pages",
            Self::Scroll => "scroll",
        }
    }

    fn from_key(key: &str) -> Option<Self> {
        match key {
            "auto" => Some(Self::Auto),
            "pages" => Some(Self::Pages),
            "scroll" => Some(Self::Scroll),
            _ => None,
        }
    }
}

/// How many pages the viewer shows side by side; `Auto` chooses from the window.
#[derive(
    Debug, Clone, Copy, Default, PartialEq, Eq, serde::Serialize, serde::Deserialize, uniffi::Enum,
)]
pub enum ViewerPages {
    /// From the window: two on a landscape tablet, else one.
    #[default]
    Auto,
    /// One page.
    One,
    /// Two pages side by side.
    Two,
}

impl ViewerPages {
    fn key(self) -> &'static str {
        match self {
            Self::Auto => "auto",
            Self::One => "one",
            Self::Two => "two",
        }
    }

    fn from_key(key: &str) -> Option<Self> {
        match key {
            "auto" => Some(Self::Auto),
            "one" => Some(Self::One),
            "two" => Some(Self::Two),
            _ => None,
        }
    }
}

/// The version of a score the viewer shows, by its name, remembered for every score.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, serde::Deserialize, uniffi::Enum)]
#[serde(tag = "type")]
pub enum VersionChoice {
    /// Every page of the PDF.
    All,
    /// The version of this name; a score without one shows its first version.
    Named {
        /// The version's name, as the viewer shows it.
        name: String,
    },
}

impl VersionChoice {
    /// The stored text: `all`, or `name:` and the name with `\\`, `\n` and `\r` escaped, so it
    /// stays on its line.
    fn key(&self) -> String {
        match self {
            Self::All => "all".to_owned(),
            Self::Named { name } => {
                let mut key = "name:".to_owned();
                for c in name.chars() {
                    match c {
                        '\\' => key.push_str("\\\\"),
                        '\n' => key.push_str("\\n"),
                        '\r' => key.push_str("\\r"),
                        c => key.push(c),
                    }
                }
                key
            }
        }
    }

    fn from_key(key: &str) -> Option<Self> {
        if key == "all" {
            return Some(Self::All);
        }
        let escaped = key.strip_prefix("name:").filter(|name| !name.is_empty())?;
        let mut name = String::new();
        let mut chars = escaped.chars();
        while let Some(c) = chars.next() {
            name.push(match (c, c == '\\') {
                (_, true) => match chars.next()? {
                    'n' => '\n',
                    'r' => '\r',
                    other => other,
                },
                (c, false) => c,
            });
        }
        Some(Self::Named { name })
    }
}

/// The smallest and largest stored viewer percentage.
pub(crate) const VIEWER_PERCENT: std::ops::RangeInclusive<u16> = 25..=400;

/// The viewer's scale; `Auto` chooses from the window.
#[derive(
    Debug, Clone, Copy, Default, PartialEq, Eq, serde::Serialize, serde::Deserialize, uniffi::Enum,
)]
#[serde(tag = "type")]
pub enum ViewerScale {
    /// From the window: fit width on a short window, else fit page.
    #[default]
    Auto,
    /// The whole page (or spread) on screen.
    FitPage,
    /// The page (or spread) as wide as the screen.
    FitWidth,
    /// The page (or spread) as tall as the screen.
    FitHeight,
    /// A percentage of the printed size.
    Percent {
        /// 25 to 400.
        value: u16,
    },
}

impl ViewerScale {
    fn key(self) -> String {
        match self {
            Self::Auto => "auto".to_owned(),
            Self::FitPage => "fit_page".to_owned(),
            Self::FitWidth => "fit_width".to_owned(),
            Self::FitHeight => "fit_height".to_owned(),
            Self::Percent { value } => value.to_string(),
        }
    }

    fn from_key(key: &str) -> Option<Self> {
        match key {
            "auto" => Some(Self::Auto),
            "fit_page" => Some(Self::FitPage),
            "fit_width" => Some(Self::FitWidth),
            "fit_height" => Some(Self::FitHeight),
            number => number
                .parse::<u16>()
                .ok()
                .filter(|value| VIEWER_PERCENT.contains(value))
                .map(|value| Self::Percent { value }),
        }
    }
}

/// Persisted user choices that are not library data.
///
/// Portrait means the logical window height exceeds its width. Sidebar
/// choices are stored per orientation so collapsing it in portrait never
/// silently changes landscape.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct UiPrefs {
    /// Grid, list or relaxed grid, as last chosen; it applies once [`Self::library_view_chosen`].
    pub library_view: LibraryView,
    /// Whether the user picked the layout. Until then it follows the window
    /// ([`crate::ui::UiModel::library_view`]).
    pub library_view_chosen: bool,
    /// How All and a composer's scores are ordered.
    pub score_sort: ScoreSort,
    /// How the Sets section orders its set cards.
    pub sets_sort: SetsSort,
    /// The ids of the sets in the user's own order, for [`SetsSort::Custom`].
    pub sets_order: Vec<String>,
    /// Whether the Sets section's archive is folded.
    pub sets_archive_collapsed: bool,
    /// Index into the library layout's sections that All and a composer's scores are narrowed
    /// to; `None` shows every score. Kept as chosen: a layout that lacks the index shows every
    /// score ([`crate::ui::UiModel::library_section`]).
    pub library_section: Option<u32>,
    /// Whether the sidebar is collapsed in portrait.
    pub sidebar_collapsed_portrait: bool,
    /// Whether the sidebar is collapsed in landscape.
    pub sidebar_collapsed_landscape: bool,
    /// [`crate::ui::browse::LibrarySection::key`] of the section on display, so Notae comes back
    /// to the same set after Android closes it while the PDF app is in front.
    pub section: String,
    /// [`crate::ui::browse::row_id`] of the score in the details pane, restored with
    /// [`Self::section`] for the same reason; `None` when the details are closed.
    pub selection: Option<String>,
    /// Where "Open" shows a score.
    pub open_scores_in: OpenScoresIn,
    /// The "Scores now open in Notae" hint was shown. A prefs file from before 0.8.0 lacks the
    /// line, so the hint is due after an update; a new install has no file and never sees it.
    pub viewer_hint_shown: bool,
    /// A stylus has touched the viewer, so from now on a finger moves the page and only the
    /// pen draws.
    pub stylus_seen: bool,
    /// The first-run tour was finished or skipped. Device-local; absent in a file from before
    /// the tour, so an update shows it once.
    pub tour_shown: bool,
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
    /// The line-by-line view is black on white paper rather than in the app's colours. This device's
    /// own choice, not synced.
    pub white_paper: bool,
    /// A tap on either side of the viewer turns or scrolls the pages. This device's own choice, not
    /// synced.
    pub edge_taps: bool,
    /// How big the line-by-line view draws its notes, in percent of their printed size: the apps
    /// take the widest drawing that shows them at least this big. This device's own choice, not
    /// synced; one of [`NOTATION_SIZES`].
    pub notation_size: u16,
    /// The drawing pen's ARGB colour, the last one chosen on this device.
    pub pen_color: u32,
    /// The highlighter's ARGB colour, the last one chosen on this device.
    pub highlighter_color: u32,
    /// The app's language as a [`LanguageChoice::tag`]: `""` (follow the system), `en` or `pl`.
    pub language: String,
    /// When the user last changed a synced setting (Open scores in, the version, native notation,
    /// the language), in unix ms; 0 when never.
    pub settings_modified: i64,
    /// When sets and favorites were last exported from this device, in unix ms; 0 when never.
    /// Device-local, not synced.
    pub last_export: i64,
}

impl Default for UiPrefs {
    fn default() -> Self {
        Self {
            library_view: LibraryView::Grid,
            library_view_chosen: false,
            score_sort: ScoreSort::Number,
            sets_sort: SetsSort::Edited,
            sets_order: Vec::new(),
            sets_archive_collapsed: false,
            library_section: None,
            sidebar_collapsed_portrait: true,
            sidebar_collapsed_landscape: false,
            section: "all".to_owned(),
            selection: None,
            open_scores_in: OpenScoresIn::Notae,
            viewer_hint_shown: false,
            stylus_seen: false,
            tour_shown: false,
            viewer_layout: ViewerLayout::Auto,
            viewer_pages: ViewerPages::Auto,
            viewer_scale: ViewerScale::Auto,
            viewer_version: None,
            native_notation: false,
            white_paper: false,
            edge_taps: true,
            notation_size: DEFAULT_NOTATION_SIZE,
            pen_color: DEFAULT_PEN_COLOR,
            highlighter_color: DEFAULT_HIGHLIGHTER_COLOR,
            language: String::new(),
            settings_modified: 0,
            last_export: 0,
        }
    }
}

/// The notation sizes, in percent, the line-by-line view may be set to.
pub const NOTATION_SIZES: std::ops::RangeInclusive<u16> = 10..=500;

/// The notation size until one is chosen: LilyPond's lyrics, 11 pt in print, then come out at
/// about 16 dp, the app's body text, so the music sits with the app's own text rather than over it.
pub const DEFAULT_NOTATION_SIZE: u16 = 65;

/// The pen's colour until another is chosen: black.
const DEFAULT_PEN_COLOR: u32 = 0xFF00_0000;

/// The highlighter's colour until another is chosen: translucent yellow.
const DEFAULT_HIGHLIGHTER_COLOR: u32 = 0x66FF_EB3B;

fn parse_bool(value: &str) -> Option<bool> {
    match value {
        "true" => Some(true),
        "false" => Some(false),
        _ => None,
    }
}

impl UiPrefs {
    /// Parses `key=value` lines. Unknown keys and invalid values are ignored
    /// one by one, so each preference falls back to its own default.
    #[must_use]
    pub fn from_text(text: &str) -> Self {
        let mut prefs = Self::default();
        let mut chosen = None;
        for (key, raw) in text.lines().filter_map(|line| line.split_once('=')) {
            let (key, value) = (key.trim(), raw.trim());
            match key {
                "library_view" => {
                    if let Some(view) = LibraryView::from_key(value) {
                        prefs.library_view = view;
                    }
                }
                "library_view_chosen" => {
                    if let Some(value) = parse_bool(value) {
                        chosen = Some(value);
                    }
                }
                "score_sort" => {
                    if let Some(sort) = ScoreSort::from_key(value) {
                        prefs.score_sort = sort;
                    }
                }
                "sets_sort" => {
                    if let Some(sort) = SetsSort::from_key(value) {
                        prefs.sets_sort = sort;
                    }
                }
                "library_section" => prefs.library_section = value.parse::<u32>().ok(),
                "sidebar_collapsed_portrait" => {
                    if let Some(collapsed) = parse_bool(value) {
                        prefs.sidebar_collapsed_portrait = collapsed;
                    }
                }
                "sidebar_collapsed_landscape" => {
                    if let Some(collapsed) = parse_bool(value) {
                        prefs.sidebar_collapsed_landscape = collapsed;
                    }
                }
                "section" if !value.is_empty() => value.clone_into(&mut prefs.section),
                "selection" => prefs.selection = Some(value.to_owned()).filter(|id| !id.is_empty()),
                "open_scores_in" => {
                    if let Some(choice) = OpenScoresIn::from_key(value) {
                        prefs.open_scores_in = choice;
                    }
                }
                "viewer_hint_shown" => {
                    if let Some(shown) = parse_bool(value) {
                        prefs.viewer_hint_shown = shown;
                    }
                }
                "stylus_seen" => {
                    if let Some(seen) = parse_bool(value) {
                        prefs.stylus_seen = seen;
                    }
                }
                "tour_shown" => {
                    if let Some(shown) = parse_bool(value) {
                        prefs.tour_shown = shown;
                    }
                }
                "viewer_layout" => {
                    if let Some(layout) = ViewerLayout::from_key(value) {
                        prefs.viewer_layout = layout;
                    }
                }
                "viewer_pages" => {
                    if let Some(pages) = ViewerPages::from_key(value) {
                        prefs.viewer_pages = pages;
                    }
                }
                "viewer_scale" => {
                    if let Some(scale) = ViewerScale::from_key(value) {
                        prefs.viewer_scale = scale;
                    }
                }
                "native_notation" => {
                    if let Some(on) = parse_bool(value) {
                        prefs.native_notation = on;
                    }
                }
                "white_paper" => {
                    if let Some(on) = parse_bool(value) {
                        prefs.white_paper = on;
                    }
                }
                "edge_taps" => {
                    if let Some(on) = parse_bool(value) {
                        prefs.edge_taps = on;
                    }
                }
                "notation_size" => {
                    if let Some(percent) = value
                        .parse::<u16>()
                        .ok()
                        .filter(|percent| NOTATION_SIZES.contains(percent))
                    {
                        prefs.notation_size = percent;
                    }
                }
                "pen_color" => {
                    if let Ok(color) = value.parse::<u32>() {
                        prefs.pen_color = color;
                    }
                }
                "highlighter_color" => {
                    if let Ok(color) = value.parse::<u32>() {
                        prefs.highlighter_color = color;
                    }
                }
                "language" => {
                    LanguageChoice::from_tag(value)
                        .tag()
                        .clone_into(&mut prefs.language);
                }
                "sets_order" => {
                    prefs.sets_order = serde_json::from_str(value).unwrap_or_default();
                }
                "sets_archive_collapsed" => prefs.sets_archive_collapsed = value == "true",
                "settings_modified" => {
                    if let Ok(ms) = value.parse::<i64>() {
                        prefs.settings_modified = ms;
                    }
                }
                "last_export" => {
                    if let Ok(ms) = value.parse::<i64>() {
                        prefs.last_export = ms;
                    }
                }
                // Not trimmed: a name may end in a space.
                "viewer_version" => prefs.viewer_version = VersionChoice::from_key(raw),
                _ => {}
            }
        }
        // A file from before the choice was recorded wrote Grid whether or not it was picked, and
        // nothing else unless it was.
        prefs.library_view_chosen = chosen.unwrap_or(prefs.library_view != LibraryView::Grid);
        prefs
    }

    /// The stored representation.
    #[must_use]
    pub fn to_text(&self) -> String {
        format!(
            "library_view={}\nlibrary_view_chosen={}\nscore_sort={}\nsets_sort={}\nsets_order={}\nsets_archive_collapsed={}\nlibrary_section={}\nsidebar_collapsed_portrait={}\nsidebar_collapsed_landscape={}\nsection={}\nselection={}\nopen_scores_in={}\nviewer_hint_shown={}\nstylus_seen={}\ntour_shown={}\nviewer_layout={}\nviewer_pages={}\nviewer_scale={}\nviewer_version={}\nnative_notation={}\nwhite_paper={}\nedge_taps={}\nnotation_size={}\npen_color={}\nhighlighter_color={}\nlanguage={}\nsettings_modified={}\nlast_export={}\n",
            self.library_view.key(),
            self.library_view_chosen,
            self.score_sort.key(),
            self.sets_sort.key(),
            // On one line: JSON escapes line breaks.
            serde_json::to_string(&self.sets_order).unwrap_or_default(),
            self.sets_archive_collapsed,
            self.library_section
                .map(|index| index.to_string())
                .unwrap_or_default(),
            self.sidebar_collapsed_portrait,
            self.sidebar_collapsed_landscape,
            self.section,
            self.selection.as_deref().unwrap_or_default(),
            self.open_scores_in.key(),
            self.viewer_hint_shown,
            self.stylus_seen,
            self.tour_shown,
            self.viewer_layout.key(),
            self.viewer_pages.key(),
            self.viewer_scale.key(),
            self.viewer_version
                .as_ref()
                .map(VersionChoice::key)
                .unwrap_or_default(),
            self.native_notation,
            self.white_paper,
            self.edge_taps,
            self.notation_size,
            self.pen_color,
            self.highlighter_color,
            self.language,
            self.settings_modified,
            self.last_export,
        )
    }

    /// Reads `file`; a missing or unreadable file yields the defaults. A missing file is a new
    /// install, which has nothing to be told about, so its viewer hint counts as shown.
    #[must_use]
    pub fn load(file: &StoreFile) -> Self {
        match file.try_read_text() {
            Ok(Some(text)) => Self::from_text(&text),
            Ok(None) => Self {
                viewer_hint_shown: true,
                ..Self::default()
            },
            Err(_) => Self::default(),
        }
    }

    /// Writes through a temporary file so a crash never leaves half a file.
    ///
    /// # Errors
    ///
    /// Returns the I/O error from writing or renaming the file. The caller
    /// keeps its in-memory preferences either way.
    pub fn save(&self, file: &StoreFile) -> io::Result<()> {
        file.write_text(&self.to_text())
    }
}

/// The language picked in Settings, or in Android's per-app language setting.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub enum LanguageChoice {
    /// Follow the system language.
    #[default]
    System,
    /// English, whatever the system language.
    English,
    /// Polish, whatever the system language.
    Polish,
}

impl LanguageChoice {
    /// The BCP 47 tag Android stores for this choice; empty for [`Self::System`].
    #[must_use]
    pub const fn tag(self) -> &'static str {
        match self {
            Self::System => "",
            Self::English => "en",
            Self::Polish => "pl",
        }
    }

    /// Reads an Android locale tag. Unsupported languages mean "follow the system".
    #[must_use]
    pub fn from_tag(tag: &str) -> Self {
        match primary_language(tag) {
            "en" => Self::English,
            "pl" => Self::Polish,
            _ => Self::System,
        }
    }

    /// Position in the Settings list.
    #[must_use]
    pub const fn index(self) -> i32 {
        match self {
            Self::System => 0,
            Self::English => 1,
            Self::Polish => 2,
        }
    }

    /// Reads a Settings list position; unknown positions mean "follow the system".
    #[must_use]
    pub const fn from_index(index: i32) -> Self {
        match index {
            1 => Self::English,
            2 => Self::Polish,
            _ => Self::System,
        }
    }
}

fn primary_language(tag: &str) -> &str {
    tag.split(['-', '_']).next().unwrap_or_default()
}
