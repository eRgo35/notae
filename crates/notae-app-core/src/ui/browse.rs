//! Library sections, composer navigation and section filtering over projected rows.

#![forbid(unsafe_code)]

use std::collections::BTreeMap;

use notae_domain::{Layout, Section};

use crate::favorites::PieceRef;
use crate::sets::{ItemKind, Set, SetItem, SetStore};
use crate::share::file_stem;
use crate::text::{Edited, PositionOf, RowStatus, SectionTitle, SetSubtitle};
use crate::ui::search::SearchRow;
use crate::ui_prefs::{ScoreSort, SetsSort};

/// One entry of the library side panel.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub enum LibrarySection {
    /// Every indexed score.
    #[default]
    All,
    /// Scores opened recently, newest first.
    Recent,
    /// Scores the user starred, newest first.
    Favorites,
    /// The list of singing sets, shown as folder cards or rows.
    Sets,
    /// One singing set's items, by set id.
    Set(String),
    /// Scores by one composer, matched case-insensitively against each person a score names.
    Composer(String),
}

impl LibrarySection {
    /// Stable key passed through the UI layer.
    #[must_use]
    pub fn key(&self) -> String {
        match self {
            Self::All => "all".to_owned(),
            Self::Recent => "recent".to_owned(),
            Self::Favorites => "favorites".to_owned(),
            Self::Sets => "sets".to_owned(),
            Self::Set(id) => format!("set:{id}"),
            Self::Composer(name) => format!("composer:{name}"),
        }
    }

    /// Parses a key; anything unknown, including the removed `needs-details` and `text-pending`
    /// sections, is the All section.
    #[must_use]
    pub fn from_key(key: &str) -> Self {
        match key {
            "recent" => Self::Recent,
            "favorites" => Self::Favorites,
            "sets" => Self::Sets,
            _ => {
                if let Some(id) = key.strip_prefix("set:") {
                    if id.trim().is_empty() {
                        Self::All
                    } else {
                        Self::Set(id.to_owned())
                    }
                } else {
                    key.strip_prefix("composer:")
                        .filter(|name| !name.trim().is_empty())
                        .map_or(Self::All, |name| Self::Composer(name.to_owned()))
                }
            }
        }
    }

    /// Large title shown above the score grid. A set's title is its name; a set that is not in
    /// `sets` is titled like the list of sets.
    #[must_use]
    pub fn title(&self, sets: &SetStore) -> SectionTitle {
        match self {
            Self::All => SectionTitle::All,
            Self::Recent => SectionTitle::Recent,
            Self::Favorites => SectionTitle::Favorites,
            Self::Set(id) => sets.get(id).map_or(SectionTitle::Sets, |set| {
                SectionTitle::Set(set.name.clone())
            }),
            Self::Sets => SectionTitle::Sets,
            Self::Composer(name) => SectionTitle::Composer(name.clone()),
        }
    }
}

/// A composer and how many scores carry that name.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ComposerCount {
    /// Spelling from the first score in library order.
    pub name: String,
    /// Number of scores.
    pub count: usize,
}

/// A fixed side-panel entry with its count and icon kind.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SectionView {
    /// Value of [`LibrarySection::key`].
    pub key: String,
    /// The section's label.
    pub label: SectionTitle,
    /// Number of scores in the section.
    pub count: usize,
    /// The section's glyph kind, as the UI's `Glyph` component names it.
    pub kind: &'static str,
}

/// Words that name a person's part rather than the person, as the catalogue writes them before a
/// name ("opr. Marcin Pospieszalski", "sł. i muz. Paweł Bębenek", "polskie tłumaczenie: …");
/// compared ignoring case.
const ROLES: [&str; 19] = [
    "adapt.",
    "harm.",
    "mel.",
    "muz.",
    "muzyka:",
    "opr.",
    "oprac.",
    "aranż.",
    "arr.",
    "sł.",
    "słowa:",
    "tekst:",
    "tekstu",
    "tł.",
    "tłum.",
    "tłumaczenie:",
    "polskie",
    "pol.",
    "i",
];

/// Words that begin a source rather than a person ("z Liturgii godzin", "na podst. 1 Kor 13").
const SOURCES: [&str; 5] = ["z", "za", "na", "wg", "według"];

/// The people a composer field names: the parts between `;`, each without the words naming its
/// part ("opr.", "sł. i muz.", …). A part that names a source rather than a person (see
/// `SOURCES`) is left out.
pub fn people(field: &str) -> impl Iterator<Item = &str> {
    field.split(';').filter_map(|part| {
        let mut person = part.trim();
        while let Some((first, rest)) = person.split_once(char::is_whitespace) {
            if !ROLES.contains(&first.to_lowercase().as_str()) {
                break;
            }
            person = rest.trim_start();
        }
        let first = person.split_whitespace().next()?.to_lowercase();
        (!SOURCES.contains(&first.as_str())).then_some(person)
    })
}

/// Whether `field` names `person`, ignoring case.
fn names(field: &str, person: &str) -> bool {
    people(field).any(|name| name.to_lowercase() == person)
}

/// Composers sorted case-insensitively; case variants of one name are merged, and a field that
/// names several people (see [`people`]) counts for each.
#[must_use]
pub fn composers(rows: &[SearchRow]) -> Vec<ComposerCount> {
    let mut by_name: BTreeMap<String, ComposerCount> = BTreeMap::new();
    for field in rows
        .iter()
        .filter_map(|row| row.composer_or_artist.as_deref())
    {
        let mut seen = Vec::new();
        for name in people(field) {
            let key = name.to_lowercase();
            if seen.contains(&key) {
                continue;
            }
            by_name
                .entry(key.clone())
                .or_insert_with(|| ComposerCount {
                    name: name.to_owned(),
                    count: 0,
                })
                .count += 1;
            seen.push(key);
        }
    }
    by_name.into_values().collect()
}

/// What the user-kept lists contribute to the sections.
#[derive(Debug, Clone, Copy)]
pub struct SectionContext<'a> {
    /// Content keys of recently opened scores, newest first.
    pub recent: &'a [String],
    /// Starred scores, newest first.
    pub favorites: &'a [PieceRef],
    /// Singing sets.
    pub sets: &'a SetStore,
}

impl Default for SectionContext<'_> {
    fn default() -> Self {
        static NO_SETS: SetStore = SetStore::empty();
        Self {
            recent: &[],
            favorites: &[],
            sets: &NO_SETS,
        }
    }
}

/// Sorts the whole library's `rows`, from library order or another layout's, by the sections of
/// `layout`: each section's scores by number, then the scores outside every section, then those
/// without a number. Sections run in number order, so only the scores outside them move, and
/// rows that tie (the same number, or none) keep their order.
pub(crate) fn sort_by_sections(rows: &mut [SearchRow], layout: Option<&Layout>) {
    rows.sort_by_cached_key(|row| {
        let number = row.id.as_deref().and_then(|id| id.parse::<u32>().ok());
        let outside = number
            .zip(layout)
            .is_none_or(|(number, layout)| layout.section_of(number).is_none());
        (outside, number.is_none(), number)
    });
}

/// Rows that belong to `section`, in the section's own order. `rows` are the library's, already
/// in its sections' order ([`crate::ui::UiModel::search_rows`]).
#[must_use]
pub fn section_rows(
    rows: &[SearchRow],
    section: &LibrarySection,
    context: &SectionContext,
) -> Vec<SearchRow> {
    match section {
        LibrarySection::All => rows.to_vec(),
        LibrarySection::Recent => context
            .recent
            .iter()
            .filter_map(|key| rows.iter().find(|row| &row.note_key == key))
            .cloned()
            .collect(),
        LibrarySection::Favorites => context
            .favorites
            .iter()
            .filter_map(|piece| rows.iter().find(|row| row.note_key == piece.key))
            .cloned()
            .collect(),
        // Sets are listed as folder cards (see [`set_cards`]).
        LibrarySection::Sets => Vec::new(),
        LibrarySection::Set(id) => context.sets.get(id).map_or_else(Vec::new, |set| {
            set_entries(rows, set)
                .into_iter()
                .filter_map(|entry| match entry {
                    SetEntry::Piece(row) => Some(row),
                    SetEntry::Note { .. } => None,
                })
                .collect()
        }),
        LibrarySection::Composer(name) => {
            let name = name.to_lowercase();
            rows.iter()
                .filter(|row| {
                    row.composer_or_artist
                        .as_deref()
                        .is_some_and(|composer| names(composer, &name))
                })
                .cloned()
                .collect()
        }
    }
}

/// Narrows `rows` of All, a composer, Recent or Favorites to the numbers of `range` (a section
/// of the library's layout) and, on Recent and Favorites, to the scores naming `composer`
/// (ignoring case). All, a composer and Favorites are then ordered by `sort`: by number they
/// keep their order, which is the sections' ([`section_rows`]); by title they are compared in
/// Unicode lower case and stably, whatever their section. Recent keeps its order, newest first.
/// Other sections' rows are returned as they are.
#[must_use]
pub fn narrow_rows(
    mut rows: Vec<SearchRow>,
    section: &LibrarySection,
    range: Option<&Section>,
    composer: Option<&str>,
    sort: ScoreSort,
) -> Vec<SearchRow> {
    let filtered = matches!(section, LibrarySection::Recent | LibrarySection::Favorites);
    if !filtered && !matches!(section, LibrarySection::All | LibrarySection::Composer(_)) {
        return rows;
    }
    if let Some(range) = range {
        rows.retain(|row| {
            row.id
                .as_deref()
                .and_then(|id| id.parse::<u32>().ok())
                .is_some_and(|number| (range.from..=range.to).contains(&number))
        });
    }
    if let Some(composer) = composer.filter(|_| filtered) {
        let composer = composer.to_lowercase();
        rows.retain(|row| {
            row.composer_or_artist
                .as_deref()
                .is_some_and(|field| names(field, &composer))
        });
    }
    if sort == ScoreSort::Title && *section != LibrarySection::Recent {
        rows.sort_by_cached_key(|row| title_key(&row.title));
    }
    rows
}

/// Indexes of the sections of `layout` that hold at least one of `rows`, in layout order.
#[must_use]
pub fn sections_present(rows: &[SearchRow], layout: Option<&Layout>) -> Vec<u32> {
    let Some(layout) = layout else {
        return Vec::new();
    };
    let mut present = vec![false; layout.sections.len()];
    for number in rows
        .iter()
        .filter_map(|row| row.id.as_deref().and_then(|id| id.parse::<u32>().ok()))
    {
        if let Some(index) = layout.section_of(number) {
            present[index] = true;
        }
    }
    present
        .iter()
        .enumerate()
        .filter(|(_, here)| **here)
        .filter_map(|(index, _)| u32::try_from(index).ok())
        .collect()
}

/// A key that sorts titles and names ignoring case, in Polish alphabet order: each of ą ć ę ł
/// ń ó ś ź ż comes right after its base letter (ź before ż), not after z.
#[must_use]
pub fn title_key(title: &str) -> Vec<(char, u8)> {
    title
        .chars()
        .flat_map(char::to_lowercase)
        .map(|c| match c {
            'ą' => ('a', 1),
            'ć' => ('c', 1),
            'ę' => ('e', 1),
            'ł' => ('l', 1),
            'ń' => ('n', 1),
            'ó' => ('o', 1),
            'ś' => ('s', 1),
            'ź' => ('z', 1),
            'ż' => ('z', 2),
            other => (other, 0),
        })
        .collect()
}

/// One item of a set, numbered from 1 across pieces and notes.
#[derive(Debug, Clone, PartialEq, Eq)]
#[allow(clippy::large_enum_variant)] // A short list built per redraw; boxing the row buys nothing.
pub enum SetEntry {
    /// A piece, numbered by `row.position`; a PDF no longer in the library is a placeholder row
    /// with `missing` set.
    Piece(SearchRow),
    /// A text note between pieces.
    Note {
        /// One-based position in the set.
        position: usize,
        /// The set item's id.
        item_id: String,
        /// The note's text.
        text: String,
    },
}

/// The set's items in set order, each piece matched to its library row by content key.
#[must_use]
pub fn set_entries(rows: &[SearchRow], set: &Set) -> Vec<SetEntry> {
    set.items
        .iter()
        .zip(1..)
        .map(|(item, position)| match &item.kind {
            ItemKind::Piece(piece) => {
                let mut row = rows
                    .iter()
                    .find(|row| row.note_key == piece.key)
                    .cloned()
                    .unwrap_or_else(|| missing_row(piece, item));
                row.item_id = Some(item.id.clone());
                row.position = Some(position);
                row.set_note.clone_from(&item.set_note);
                SetEntry::Piece(row)
            }
            ItemKind::Note { text } => SetEntry::Note {
                position,
                item_id: item.id.clone(),
                text: text.clone(),
            },
        })
        .collect()
}

/// The stand-in for a piece whose PDF is not in the library: the number and title a shared set gave it, else titled
/// by its stored file name.
fn missing_row(piece: &PieceRef, item: &SetItem) -> SearchRow {
    SearchRow {
        id: item.number.clone(),
        title: item.title.clone().unwrap_or_else(|| file_stem(&piece.path)),
        composer_or_artist: None,
        tags: Vec::new(),
        status: RowStatus::MissingFromLibrary,
        relative_path: piece.path.clone(),
        note_key: piece.key.clone(),
        text_pending: false,
        title_origin: notae_domain::MetadataOrigin::Unset,
        composer_origin: notae_domain::MetadataOrigin::Unset,
        text_snippet: None,
        item_id: None,
        position: None,
        missing: true,
        set_note: None,
        modern_from_page: None,
        page_sets: None,
        notation: None,
        versions: None,
    }
}

/// An open set's subtitle: its date, and how many pieces and notes it holds.
#[must_use]
pub fn set_subtitle(set: &Set) -> SetSubtitle {
    let notes = set
        .items
        .iter()
        .filter(|item| matches!(item.kind, ItemKind::Note { .. }))
        .count();
    SetSubtitle {
        date: set.date.clone(),
        pieces: set.items.len() - notes,
        notes,
    }
}

/// The id that selects `row`: its set item id inside a set, so each copy of a repeated piece is
/// its own row, and its note key everywhere else.
/// The row's selection id: its set item id inside a set, otherwise its content key.
#[must_use]
pub fn row_id(row: &SearchRow) -> &str {
    row.item_id.as_deref().unwrap_or(&row.note_key)
}

/// Where a row sits among its section's rows, with the selection ids ([`row_id`]) of the rows
/// either side.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Neighbours {
    /// The previous row's selection id.
    pub previous: Option<String>,
    /// The next row's selection id.
    pub next: Option<String>,
    /// One-based index of the row.
    pub position: usize,
    /// Rows in the section.
    pub total: usize,
}

impl Neighbours {
    /// The row's place, shown in the details pane as "2 of 5".
    #[must_use]
    pub const fn position_of(&self) -> PositionOf {
        PositionOf {
            position: self.position,
            total: self.total,
        }
    }
}

/// The neighbours of the row selected by `id` in `rows`, without wrapping and skipping rows
/// missing from the library; `None` when no row has that [`row_id`].
#[must_use]
pub fn neighbours(rows: &[SearchRow], id: &str) -> Option<Neighbours> {
    let index = rows.iter().position(|row| row_id(row) == id)?;
    let selectable = |row: &&SearchRow| !row.missing;
    Some(Neighbours {
        previous: rows
            .iter()
            .take(index)
            .rev()
            .find(selectable)
            .map(|row| row_id(row).to_owned()),
        next: rows
            .iter()
            .skip(index + 1)
            .find(selectable)
            .map(|row| row_id(row).to_owned()),
        position: index + 1,
        total: rows.len(),
    })
}

/// The fixed side-panel sections with their counts.
#[must_use]
pub fn sections(rows: &[SearchRow], context: &SectionContext) -> Vec<SectionView> {
    [
        (LibrarySection::All, "library"),
        (LibrarySection::Recent, "schedule"),
        (LibrarySection::Favorites, "star"),
        (LibrarySection::Sets, "folder"),
    ]
    .into_iter()
    .map(|(section, kind)| SectionView {
        key: section.key(),
        label: section.title(context.sets),
        count: if section == LibrarySection::Sets {
            context.sets.sets_by_modified().len()
        } else {
            section_rows(rows, &section, context).len()
        },
        kind,
    })
    .collect()
}

/// One folder card of the Sets section.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SetCard {
    /// The set's id.
    pub id: String,
    /// The set's name.
    pub name: String,
    /// The set's ISO `YYYY-MM-DD` date, if it has one.
    pub date: Option<String>,
    /// How many items (pieces and notes) the set holds.
    pub count: usize,
    /// How many of them are pieces, counting each copy of a repeated piece.
    pub pieces: usize,
    /// How many of them are text notes.
    pub notes: usize,
    /// When the set was last edited, relative to now.
    pub edited: Edited,
    /// Content keys of the set's first pieces (notes skipped, repeats kept), for the card's stack.
    pub preview_keys: Vec<String>,
    /// In the archive.
    pub archived: bool,
}

/// How many pieces a set card previews.
const CARD_PREVIEWS: usize = 3;

/// The folder cards of the Sets section, in the order `sort` gives (`order` is the user's own, for
/// [`SetsSort::Custom`]), the archived ones after all the others. `now` is Unix seconds.
#[must_use]
pub fn set_cards(sets: &SetStore, sort: SetsSort, order: &[String], now: u64) -> Vec<SetCard> {
    let mut sorted = match sort {
        SetsSort::Custom => sets.sets_in(order),
        _ => sets.sets_by(sort),
    };
    sorted.sort_by_key(|set| set.archived);
    sorted
        .into_iter()
        .map(|set| {
            let subtitle = set_subtitle(set);
            SetCard {
                id: set.id.clone(),
                name: set.name.clone(),
                date: set.date.clone(),
                count: set.items.len(),
                pieces: subtitle.pieces,
                notes: subtitle.notes,
                edited: edited(set.modified, now),
                preview_keys: set
                    .items
                    .iter()
                    .filter_map(|item| match &item.kind {
                        ItemKind::Piece(piece) => Some(piece.key.clone()),
                        ItemKind::Note { .. } => None,
                    })
                    .take(CARD_PREVIEWS)
                    .collect(),
                archived: set.archived,
            }
        })
        .collect()
}

/// Today, yesterday, or else the day it happened. `modified` and `now` are Unix
/// seconds; days are counted in UTC.
#[must_use]
pub fn edited(modified: u64, now: u64) -> Edited {
    const DAY: u64 = 86_400;
    let days = (now / DAY).saturating_sub(modified / DAY);
    match days {
        0 => Edited::Today,
        1 => Edited::Yesterday,
        _ => {
            let (year, month, day) = civil_from_days(modified / DAY);
            Edited::On(format!("{year:04}-{month:02}-{day:02}"))
        }
    }
}

/// The calendar date `days` after 1970-01-01 (Howard Hinnant's `civil_from_days`).
pub(crate) fn civil_from_days(days: u64) -> (i64, u32, u32) {
    let z = i64::try_from(days).unwrap_or(0) + 719_468;
    let era = z.div_euclid(146_097);
    let doe = z.rem_euclid(146_097);
    let yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let day = doy - (153 * mp + 2) / 5 + 1;
    let month = if mp < 10 { mp + 3 } else { mp - 9 };
    let year = yoe + era * 400 + i64::from(month <= 2);
    (
        year,
        u32::try_from(month).unwrap_or(1),
        u32::try_from(day).unwrap_or(1),
    )
}
