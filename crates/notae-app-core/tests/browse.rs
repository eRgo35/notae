//! Library sections, composers, Recent and Favorites over projected rows, and row neighbours.

use notae_app_core::favorites::PieceRef;
use notae_app_core::operations::events::OperationEvent;
use notae_app_core::sets::{SetFields, SetStore};
use notae_app_core::text::RowStatus;
use notae_app_core::ui::UiModel;
use notae_app_core::ui::browse::{
    ComposerCount, LibrarySection, SectionContext, SetEntry, composers, neighbours, section_rows,
    sections, set_cards, set_entries, set_subtitle,
};
use notae_app_core::ui::search::SearchRow;
use notae_domain::{Layout, MetadataOrigin, Section};

fn row(
    key: char,
    id: Option<&str>,
    title: &str,
    composer: Option<&str>,
    pending: bool,
) -> SearchRow {
    SearchRow {
        id: id.map(str::to_owned),
        title: title.to_owned(),
        composer_or_artist: composer.map(str::to_owned),
        tags: Vec::new(),
        status: if pending {
            RowStatus::TextPending
        } else {
            RowStatus::Ready
        },
        relative_path: format!("{title}.pdf"),
        note_key: key.to_string().repeat(64),
        text_pending: pending,
        title_origin: MetadataOrigin::FilenameDerived,
        composer_origin: MetadataOrigin::Unset,
        text_snippet: None,
        item_id: None,
        position: None,
        missing: false,
        set_note: None,
        modern_from_page: None,
        page_sets: None,
        notation: None,
        versions: None,
    }
}

fn library() -> Vec<SearchRow> {
    vec![
        row(
            'a',
            Some("12"),
            "Clair de lune",
            Some("Claude Debussy"),
            false,
        ),
        row('b', Some("14"), "Cantique", Some("Gabriel Fauré"), true),
        row('c', None, "Scarborough Fair", Some("traditional"), false),
        row('d', Some("17"), "Pavane", Some("gabriel fauré"), false),
        row('e', Some("20"), "Untitled sketch", None, false),
    ]
}

#[test]
fn section_keys_round_trip() {
    for section in [
        LibrarySection::All,
        LibrarySection::Recent,
        LibrarySection::Favorites,
        LibrarySection::Sets,
        LibrarySection::Set("0123456789abcdef".to_owned()),
        LibrarySection::Composer("Gabriel Fauré".to_owned()),
    ] {
        assert_eq!(LibrarySection::from_key(&section.key()), section);
    }
}

#[test]
fn unknown_or_empty_keys_fall_back_to_all() {
    assert_eq!(LibrarySection::from_key("nonsense"), LibrarySection::All);
    assert_eq!(LibrarySection::from_key("composer:"), LibrarySection::All);
    // Keys of the removed sections (for example from an older saved selection) mean All.
    for removed in ["needs-details", "text-pending"] {
        assert_eq!(LibrarySection::from_key(removed), LibrarySection::All);
    }
}

#[test]
fn composers_merge_case_variants_and_sort_by_name() {
    assert_eq!(
        composers(&library()),
        vec![
            ComposerCount {
                name: "Claude Debussy".to_owned(),
                count: 1
            },
            ComposerCount {
                name: "Gabriel Fauré".to_owned(),
                count: 2
            },
            ComposerCount {
                name: "traditional".to_owned(),
                count: 1
            },
        ]
    );
}

#[test]
fn composer_sections_filter_rows_case_insensitively() {
    let faure = section_rows(
        &library(),
        &LibrarySection::Composer("GABRIEL FAURÉ".to_owned()),
        &SectionContext::default(),
    );
    assert_eq!(faure.len(), 2);
}

#[test]
fn rows_without_a_number_composer_or_text_stay_in_the_library() {
    let all = section_rows(&library(), &LibrarySection::All, &SectionContext::default());
    assert_eq!(all.len(), 5, "no row is hidden for missing details or text");
}

#[test]
fn recent_section_follows_recent_order_and_skips_unknown_keys() {
    let recent = vec!["d".repeat(64), "z".repeat(64), "a".repeat(64)];
    let titles: Vec<String> = section_rows(
        &library(),
        &LibrarySection::Recent,
        &SectionContext {
            recent: &recent,
            favorites: &[],
            ..SectionContext::default()
        },
    )
    .into_iter()
    .map(|row| row.title)
    .collect();
    assert_eq!(titles, ["Pavane", "Clair de lune"]);
}

#[test]
fn fixed_sections_report_counts() {
    let recent = vec!["a".repeat(64)];
    let views = sections(
        &library(),
        &SectionContext {
            recent: &recent,
            favorites: &[],
            ..SectionContext::default()
        },
    );
    let summary: Vec<(String, usize)> = views
        .into_iter()
        .map(|view| (view.key, view.count))
        .collect();
    assert_eq!(
        summary,
        [
            ("all".to_owned(), 5),
            ("recent".to_owned(), 1),
            ("favorites".to_owned(), 0),
            ("sets".to_owned(), 0),
        ]
    );
}

fn piece(key: char, title: &str) -> PieceRef {
    PieceRef {
        key: key.to_string().repeat(64),
        path: format!("{title}.pdf"),
    }
}

#[test]
fn favorites_section_lists_newest_first_and_skips_missing() {
    // `Favorites::items` is newest first; a piece no longer in the library is left out.
    let favorites = vec![
        piece('d', "Pavane"),
        piece('z', "Gone"),
        piece('a', "Clair de lune"),
    ];
    let context = SectionContext {
        recent: &[],
        favorites: &favorites,
        ..SectionContext::default()
    };
    let titles: Vec<String> = section_rows(&library(), &LibrarySection::Favorites, &context)
        .into_iter()
        .map(|row| row.title)
        .collect();
    assert_eq!(titles, ["Pavane", "Clair de lune"]);
}

#[test]
fn sections_include_favorites_with_count() {
    let favorites = vec![piece('b', "Cantique"), piece('z', "Gone")];
    let views = sections(
        &library(),
        &SectionContext {
            recent: &[],
            favorites: &favorites,
            ..SectionContext::default()
        },
    );
    let summary: Vec<(String, usize, &str)> = views
        .into_iter()
        .map(|view| (view.key, view.count, view.kind))
        .collect();
    assert_eq!(
        summary,
        [
            ("all".to_owned(), 5, "library"),
            ("recent".to_owned(), 0, "schedule"),
            ("favorites".to_owned(), 1, "star"),
            ("sets".to_owned(), 0, "folder"),
        ]
    );
}

#[test]
fn favorites_key_round_trips() {
    assert_eq!(LibrarySection::Favorites.key(), "favorites");
    assert_eq!(
        LibrarySection::from_key("favorites"),
        LibrarySection::Favorites
    );
}

fn keys(rows: &[SearchRow]) -> Vec<String> {
    rows.iter().map(|row| row.note_key.clone()).collect()
}

#[test]
fn neighbours_follow_row_order_without_wrapping() {
    let rows = library();
    let keys = keys(&rows);

    let first = neighbours(&rows, &keys[0]).expect("first row is present");
    assert_eq!(
        (first.previous, first.next.as_deref()),
        (None, Some(&*keys[1]))
    );
    assert_eq!((first.position, first.total), (1, 5));

    let middle = neighbours(&rows, &keys[2]).expect("middle row is present");
    assert_eq!(middle.previous.as_deref(), Some(&*keys[1]));
    assert_eq!(middle.next.as_deref(), Some(&*keys[3]));

    let last = neighbours(&rows, &keys[4]).expect("last row is present");
    assert_eq!(
        (last.previous.as_deref(), last.next),
        (Some(&*keys[3]), None)
    );
    assert_eq!((last.position, last.total), (5, 5));
}

#[test]
fn neighbours_of_a_single_or_missing_row() {
    let rows = library();
    assert!(neighbours(&[], "a").is_none());
    assert!(neighbours(&rows, &"z".repeat(64)).is_none());
    let single = neighbours(&rows[..1], &rows[0].note_key).expect("row is present");
    assert_eq!((single.previous, single.next), (None, None));
    assert_eq!((single.position, single.total), (1, 1));
}

fn model_with_library() -> UiModel {
    let mut model = UiModel::new();
    model.set_search_rows(library());
    model
}

#[test]
fn preview_neighbours_follow_the_current_section_not_the_whole_library() {
    let mut model = model_with_library();
    model
        .select_section(LibrarySection::Composer("Gabriel Fauré".to_owned()))
        .expect("no preferences file to save");
    let pavane = "d".repeat(64);
    model.select_note(Some(pavane.clone()));
    let nav = model
        .preview_neighbours()
        .expect("selection is in the section");
    assert_eq!(nav.previous.as_deref(), Some("b".repeat(64).as_str()));
    assert_eq!(nav.next, None, "Pavane is last among the Fauré scores");
    assert_eq!((nav.position, nav.total), (2, 2));
}

/// Sections 100-199 and 300-399.
fn christmas() -> Layout {
    let section = |from, to, name: &str| Section {
        from,
        to,
        name: name.to_owned(),
        name_en: None,
    };
    Layout {
        name: None,
        release: None,
        scrollbar_step: None,
        sections: vec![section(100, 199, "Adwent"), section(300, 399, "Kolędy")],
        tags_en: Default::default(),
    }
}

fn take(model: &mut UiModel, event: OperationEvent) {
    model.apply_operation_event(event).expect("applies");
}

/// In library order; 250 is between the sections, and the last has no number.
fn seasons() -> Vec<SearchRow> {
    vec![
        row('a', Some("101"), "Rorate", Some("Bach"), false),
        row('b', Some("250"), "Pange lingua", Some("Bach"), false),
        row('c', Some("250"), "Tantum ergo", None, false),
        row('d', Some("310"), "Gloria", Some("Bach"), false),
        row('e', None, "Amen", Some("Bach"), false),
    ]
}

fn visible(model: &UiModel) -> String {
    let rows = model.visible_rows();
    rows.iter()
        .filter_map(|row| row.note_key.chars().next())
        .collect()
}

#[test]
fn rows_and_neighbours_follow_the_librarys_sections() {
    let mut model = UiModel::new();
    take(&mut model, OperationEvent::LibraryLayout(Some(christmas())));
    model.set_search_rows(seasons());
    assert_eq!(visible(&model), "adbce");

    model.select_note(Some("a".repeat(64)));
    let first = model.preview_neighbours().expect("in the section");
    assert_eq!((&first.previous, first.next), (&None, Some("d".repeat(64))));
    model.select_note(Some("b".repeat(64)));
    let other = model.preview_neighbours().expect("in the section");
    assert_eq!(other.previous, Some("d".repeat(64)));
    assert_eq!(other.next, Some("c".repeat(64)));
    assert_eq!((other.position, other.total), (3, 5));

    model
        .select_section(LibrarySection::Composer("Bach".to_owned()))
        .expect("no preferences file to save");
    assert_eq!(visible(&model), "adbe");
}

#[test]
fn a_changed_layout_reorders_the_rows_already_there() {
    let mut model = UiModel::new();
    model.set_search_rows(seasons());
    assert_eq!(visible(&model), "abcde");
    take(&mut model, OperationEvent::LibraryLayout(Some(christmas())));
    assert_eq!(visible(&model), "adbce");
    take(&mut model, OperationEvent::LibraryLayout(None));
    assert_eq!(visible(&model), "abcde");

    // No score is in a section.
    let mut elsewhere = christmas();
    elsewhere.sections.truncate(1);
    elsewhere.sections[0].from = 120;
    take(&mut model, OperationEvent::LibraryLayout(Some(elsewhere)));
    assert_eq!(visible(&model), "abcde");
}

/// Sections 1-100 "Pieśni" and 101-200 "Psalmy".
fn hymnal() -> Layout {
    let section = |from, to, name: &str| Section {
        from,
        to,
        name: name.to_owned(),
        name_en: None,
    };
    Layout {
        name: None,
        release: None,
        scrollbar_step: None,
        sections: vec![section(1, 100, "Pieśni"), section(101, 200, "Psalmy")],
        tags_en: Default::default(),
    }
}

/// 201 is outside both sections; the last has no number.
fn hymns() -> Vec<SearchRow> {
    vec![
        row('a', Some("5"), "Barka", Some("Bach"), false),
        row('b', Some("150"), "Psalm 150", Some("Bach"), false),
        row('c', Some("101"), "Psalm 1", Some("Gelineau"), false),
        row('d', Some("100"), "Zdrowaś", Some("Bach"), false),
        row('e', Some("201"), "Hymn", Some("Bach"), false),
        row('f', None, "Amen", Some("Bach"), false),
    ]
}

#[test]
fn section_filter_keeps_only_that_range() {
    let mut model = UiModel::new();
    take(&mut model, OperationEvent::LibraryLayout(Some(hymnal())));
    model.set_search_rows(hymns());
    assert_eq!(visible(&model), "adcbef");

    model.select_library_section(Some(1)).expect("no file");
    assert_eq!(model.library_section(), Some(1));
    assert_eq!(visible(&model), "cb", "only 101-200");

    model
        .select_section(LibrarySection::Composer("Bach".to_owned()))
        .expect("no file");
    assert_eq!(visible(&model), "b", "the section and the composer combine");

    model.select_library_section(None).expect("no file");
    assert_eq!(model.library_section(), None);
    assert_eq!(visible(&model), "adbef");
    model.select_section(LibrarySection::All).expect("no file");
    assert_eq!(visible(&model), "adcbef");
}

#[test]
fn section_filter_leaves_other_sections_alone() {
    let mut model = UiModel::new();
    take(&mut model, OperationEvent::LibraryLayout(Some(hymnal())));
    model.set_search_rows(hymns());
    model.select_library_section(Some(0)).expect("no file");
    model
        .set_score_sort(notae_app_core::ui_prefs::ScoreSort::Title)
        .expect("no file");
    model.record_opened(&"e".repeat(64)).expect("no file");
    model.record_opened(&"a".repeat(64)).expect("no file");
    model
        .select_section(LibrarySection::Recent)
        .expect("no file");
    assert_eq!(visible(&model), "ae", "Recent keeps its own order and rows");
}

#[test]
fn section_filter_out_of_range_is_none() {
    let mut model = UiModel::new();
    take(&mut model, OperationEvent::LibraryLayout(Some(hymnal())));
    model.set_search_rows(hymns());
    model.select_library_section(Some(9)).expect("no file");
    assert_eq!(model.library_section(), None);
    assert_eq!(visible(&model), "adcbef");

    // Without a layout no section is chosen either.
    model.select_library_section(Some(0)).expect("no file");
    take(&mut model, OperationEvent::LibraryLayout(None));
    assert_eq!(model.library_section(), None);
    assert_eq!(visible(&model), "adcbef", "by number, nothing filtered");
}

#[test]
fn title_sort_is_case_insensitive_and_keeps_unnumbered() {
    let mut model = UiModel::new();
    take(&mut model, OperationEvent::LibraryLayout(Some(hymnal())));
    model.set_search_rows(vec![
        row('a', Some("3"), "żal", None, false),
        row('b', Some("150"), "Anima", None, false),
        row('c', None, "łza", None, false),
        row('d', Some("1"), "ala", None, false),
        row('e', Some("7"), "Zdrowaś", None, false),
        row('f', Some("8"), "Lux", None, false),
    ]);
    model
        .set_score_sort(notae_app_core::ui_prefs::ScoreSort::Title)
        .expect("no file");
    let titles: Vec<String> = model
        .visible_rows()
        .into_iter()
        .map(|row| row.title)
        .collect();
    assert_eq!(titles, ["ala", "Anima", "Lux", "łza", "Zdrowaś", "żal"]);

    model
        .set_score_sort(notae_app_core::ui_prefs::ScoreSort::Number)
        .expect("no file");
    assert_eq!(visible(&model), "daefbc");
}

#[test]
fn a_search_keeps_its_own_order() {
    let mut model = UiModel::new();
    take(&mut model, OperationEvent::LibraryLayout(Some(christmas())));
    let mut hits = seasons();
    hits.reverse();
    let rows = hits.clone();
    let query = "a".to_owned();
    take(&mut model, OperationEvent::SearchRows { query, rows });
    assert_eq!(model.search_rows(), hits);
    // Nor does a layout that arrives meanwhile touch the hits.
    take(&mut model, OperationEvent::LibraryLayout(None));
    assert_eq!(model.search_rows(), hits);

    take(&mut model, OperationEvent::LibraryLayout(Some(christmas())));
    let (query, rows) = (String::new(), seasons());
    take(&mut model, OperationEvent::SearchRows { query, rows });
    assert_eq!(visible(&model), "adbce");
}

#[test]
fn preview_neighbours_are_absent_when_the_selection_is_outside_the_section() {
    // For example a Search result opened while another section is current.
    let mut model = model_with_library();
    model
        .select_section(LibrarySection::Composer("traditional".to_owned()))
        .expect("no preferences file to save");
    model.select_note(Some("a".repeat(64)));
    assert!(
        model.selected_row().is_some(),
        "the preview itself still shows"
    );
    assert!(model.preview_neighbours().is_none());
}

#[test]
fn removed_selection_closes_the_preview_and_is_not_resurrected() {
    let mut model = model_with_library();
    let key = "b".repeat(64);
    model.select_note(Some(key.clone()));
    let mut remaining = library();
    remaining.retain(|row| row.note_key != key);
    model.set_search_rows(remaining);
    assert!(model.selected_row().is_none());
    // The score returns after a later scan: the old selection must not reopen on its own.
    model.set_search_rows(library());
    assert!(model.selected_row().is_none());
}

#[test]
fn empty_library_has_no_preview() {
    let mut model = model_with_library();
    model.select_note(Some("a".repeat(64)));
    model.set_search_rows(Vec::new());
    assert!(model.selected_row().is_none());
    assert!(model.preview_neighbours().is_none());
}

fn set_fields(name: &str) -> SetFields {
    SetFields {
        name: name.to_owned(),
        date: None,
        notes: None,
    }
}

#[test]
fn sets_section_counts_sets() {
    let mut store = SetStore::default();
    store.create(set_fields("Wszystkich Świętych"), 10);
    store.create(set_fields("Dzień Zaduszny"), 20);
    let context = SectionContext {
        sets: &store,
        ..SectionContext::default()
    };
    let summary: Vec<(String, usize, &str)> = sections(&library(), &context)
        .into_iter()
        .map(|view| (view.key, view.count, view.kind))
        .collect();
    assert_eq!(
        summary,
        [
            ("all".to_owned(), 5, "library"),
            ("recent".to_owned(), 0, "schedule"),
            ("favorites".to_owned(), 0, "star"),
            ("sets".to_owned(), 2, "folder"),
        ]
    );
    // The Sets list shows folder cards, not score rows.
    assert!(section_rows(&library(), &LibrarySection::Sets, &context).is_empty());
}

#[test]
fn set_key_round_trips() {
    assert_eq!(LibrarySection::Sets.key(), "sets");
    assert_eq!(LibrarySection::from_key("sets"), LibrarySection::Sets);
    let set = LibrarySection::Set("0123456789abcdef".to_owned());
    assert_eq!(set.key(), "set:0123456789abcdef");
    assert_eq!(LibrarySection::from_key("set:0123456789abcdef"), set);
    assert_eq!(LibrarySection::from_key("set:"), LibrarySection::All);
}

const NOV_1_2026: u64 = 1_793_491_200;
const DAY: u64 = 86_400;

/// A store with one set holding `items` (a key letter, or `None` for a note), in order.
fn store_with(items: &[Option<char>]) -> (SetStore, String) {
    let mut store = SetStore::default();
    let id = store.create(set_fields("Wszystkich Świętych"), 10);
    for item in items {
        match item {
            Some(key) => {
                let path = library()
                    .into_iter()
                    .find(|row| row.note_key.starts_with(*key))
                    .map_or_else(|| "Psalmy/Psalm 23.pdf".to_owned(), |row| row.relative_path);
                store.add_piece(&id, piece_at(*key, &path), 10);
            }
            None => {
                store.add_note(&id, "Psalm: kantor śpiewa wersety".to_owned(), 10);
            }
        }
    }
    (store, id)
}

fn piece_at(key: char, path: &str) -> PieceRef {
    PieceRef {
        key: key.to_string().repeat(64),
        path: path.to_owned(),
    }
}

fn item_ids(store: &SetStore, id: &str) -> Vec<String> {
    store
        .get(id)
        .expect("set exists")
        .items
        .iter()
        .map(|item| item.id.clone())
        .collect()
}

#[test]
fn set_rows_follow_set_order_with_repeats() {
    let (store, id) = store_with(&[Some('b'), Some('a'), Some('b')]);
    let context = SectionContext {
        sets: &store,
        ..SectionContext::default()
    };
    let rows = section_rows(&library(), &LibrarySection::Set(id.clone()), &context);
    let titles: Vec<&str> = rows.iter().map(|row| row.title.as_str()).collect();
    assert_eq!(titles, ["Cantique", "Clair de lune", "Cantique"]);
    let ids: Vec<String> = rows.iter().filter_map(|row| row.item_id.clone()).collect();
    assert_eq!(
        ids,
        item_ids(&store, &id),
        "each copy carries its own item id"
    );
    assert!(rows.iter().all(|row| !row.missing));
    // Outside a set, rows carry no item id.
    assert!(
        section_rows(&library(), &LibrarySection::All, &context)
            .iter()
            .all(|row| row.item_id.is_none())
    );
    // A set that does not exist has no rows.
    assert!(
        section_rows(
            &library(),
            &LibrarySection::Set("ffff".to_owned()),
            &context
        )
        .is_empty()
    );
}

#[test]
fn missing_piece_becomes_placeholder_in_place() {
    let (store, id) = store_with(&[Some('a'), Some('f'), Some('c')]);
    let context = SectionContext {
        sets: &store,
        ..SectionContext::default()
    };
    let rows = section_rows(&library(), &LibrarySection::Set(id.clone()), &context);
    let titles: Vec<&str> = rows.iter().map(|row| row.title.as_str()).collect();
    assert_eq!(titles, ["Clair de lune", "Psalm 23", "Scarborough Fair"]);
    let missing = &rows[1];
    assert!(missing.missing);
    assert_eq!(missing.note_key, "f".repeat(64));
    assert_eq!(missing.relative_path, "Psalmy/Psalm 23.pdf");
    assert_eq!(missing.item_id.as_ref(), Some(&item_ids(&store, &id)[1]));
    assert!(!rows[0].missing && !rows[2].missing);
}

#[test]
fn set_entries_number_notes_and_pieces() {
    let (store, id) = store_with(&[Some('a'), None, Some('f'), Some('a')]);
    let set = store.get(&id).expect("set exists");
    let ids = item_ids(&store, &id);
    let entries = set_entries(&library(), set);
    assert_eq!(entries.len(), 4);
    match &entries[0] {
        SetEntry::Piece(row) => {
            assert_eq!(row.position, Some(1));
            assert_eq!(row.title, "Clair de lune");
            assert_eq!(row.item_id.as_ref(), Some(&ids[0]));
        }
        other => panic!("first entry is a piece: {other:?}"),
    }
    assert_eq!(
        entries[1],
        SetEntry::Note {
            position: 2,
            item_id: ids[1].clone(),
            text: "Psalm: kantor śpiewa wersety".to_owned(),
        }
    );
    match &entries[2] {
        SetEntry::Piece(row) => {
            assert_eq!(row.position, Some(3));
            assert!(row.missing, "a missing piece keeps its number");
        }
        other => panic!("third entry is a piece: {other:?}"),
    }
    match &entries[3] {
        SetEntry::Piece(row) => {
            assert_eq!(row.position, Some(4));
            assert_eq!(row.item_id.as_ref(), Some(&ids[3]));
        }
        other => panic!("fourth entry is a piece: {other:?}"),
    }
}

#[test]
fn neighbours_in_set_with_repeats_use_item_ids() {
    let (store, id) = store_with(&[Some('a'), Some('b'), Some('a')]);
    let context = SectionContext {
        sets: &store,
        ..SectionContext::default()
    };
    let rows = section_rows(&library(), &LibrarySection::Set(id.clone()), &context);
    let ids = item_ids(&store, &id);

    let second = neighbours(&rows, &ids[2]).expect("the second copy is present");
    assert_eq!(second.previous.as_deref(), Some(ids[1].as_str()));
    assert_eq!(second.next, None, "the second copy is last");
    assert_eq!((second.position, second.total), (3, 3));

    let first = neighbours(&rows, &ids[0]).expect("the first copy is present");
    assert_eq!(first.previous, None);
    assert_eq!(first.next.as_deref(), Some(ids[1].as_str()));
    assert_eq!((first.position, first.total), (1, 3));

    // Inside a set the note key no longer names a row: it would be ambiguous.
    assert!(neighbours(&rows, &"a".repeat(64)).is_none());
}

#[test]
fn neighbours_skip_missing_rows() {
    let (store, id) = store_with(&[Some('a'), Some('f'), Some('c')]);
    let context = SectionContext {
        sets: &store,
        ..SectionContext::default()
    };
    let rows = section_rows(&library(), &LibrarySection::Set(id.clone()), &context);
    let ids = item_ids(&store, &id);
    assert!(rows[1].missing);

    let first = neighbours(&rows, &ids[0]).expect("first piece is present");
    assert_eq!(first.next.as_deref(), Some(ids[2].as_str()));
    let last = neighbours(&rows, &ids[2]).expect("last piece is present");
    assert_eq!(last.previous.as_deref(), Some(ids[0].as_str()));
    assert_eq!(last.next, None);
}

#[test]
fn set_rows_carry_their_set_position() {
    let (store, id) = store_with(&[Some('a'), None, Some('f'), Some('a')]);
    let context = SectionContext {
        sets: &store,
        ..SectionContext::default()
    };
    let rows = section_rows(&library(), &LibrarySection::Set(id), &context);
    let positions: Vec<Option<usize>> = rows.iter().map(|row| row.position).collect();
    assert_eq!(
        positions,
        [Some(1), Some(3), Some(4)],
        "notes keep their number"
    );
    assert!(
        section_rows(&library(), &LibrarySection::All, &context)
            .iter()
            .all(|row| row.position.is_none())
    );
}

#[test]
fn set_subtitle_counts_pieces_and_notes() {
    use notae_app_core::text::SetSubtitle;
    let (mut store, id) =
        store_with(&[Some('a'), None, Some('b'), Some('c'), Some('d'), Some('e')]);
    store.update(
        &id,
        SetFields {
            name: "Wszystkich Świętych".to_owned(),
            date: Some("2026-11-01".to_owned()),
            notes: None,
        },
        10,
    );
    assert_eq!(
        set_subtitle(store.get(&id).expect("set")),
        SetSubtitle {
            date: Some("2026-11-01".to_owned()),
            pieces: 5,
            notes: 1,
        }
    );
    let (store, id) = store_with(&[Some('a'), Some('b')]);
    assert_eq!(
        set_subtitle(store.get(&id).expect("set")),
        SetSubtitle {
            date: None,
            pieces: 2,
            notes: 0,
        }
    );
    let (store, id) = store_with(&[]);
    assert_eq!(
        set_subtitle(store.get(&id).expect("set")),
        SetSubtitle {
            date: None,
            pieces: 0,
            notes: 0,
        }
    );
}

#[test]
fn edited_buckets_by_day() {
    use notae_app_core::text::Edited;
    use notae_app_core::ui::browse::edited;
    // 1 December 2026, noon UTC.
    let now = NOV_1_2026 + 30 * DAY + 12 * 3600;
    assert_eq!(edited(now - 3600, now), Edited::Today);
    assert_eq!(edited(now - DAY, now), Edited::Yesterday);
    // From two days ago on, the date is shown: never "N days ago".
    assert_eq!(
        edited(now - 3 * DAY, now),
        Edited::On("2026-11-28".to_owned())
    );
    assert_eq!(
        edited(now - 2 * DAY, now),
        Edited::On("2026-11-29".to_owned())
    );
    assert_eq!(
        edited(now - 7 * DAY, now),
        Edited::On("2026-11-24".to_owned())
    );
    assert_eq!(
        edited(now - 10 * DAY, now),
        Edited::On("2026-11-21".to_owned())
    );
    assert_eq!(
        edited(NOV_1_2026 + 600, now),
        Edited::On("2026-11-01".to_owned())
    );
    // A clock that went backwards is not "in the future".
    assert_eq!(edited(now + DAY, now), Edited::Today);
}

#[test]
fn missing_piece_has_missing_status() {
    use notae_app_core::text::RowStatus;
    let (store, id) = store_with(&[Some('a'), Some('f')]);
    let context = SectionContext {
        sets: &store,
        ..SectionContext::default()
    };
    let rows = section_rows(&library(), &LibrarySection::Set(id), &context);
    assert_eq!(rows[1].status, RowStatus::MissingFromLibrary);
    assert_eq!(rows[0].status, RowStatus::Ready);
}

#[test]
fn set_card_previews_skip_notes_and_stop_at_three() {
    let preview_keys = |items: &[Option<char>]| {
        let (store, _) = store_with(items);
        set_cards(
            &store,
            notae_app_core::ui_prefs::SetsSort::Edited,
            &[],
            NOV_1_2026,
        )[0]
        .preview_keys
        .clone()
    };
    let key = |letter: char| letter.to_string().repeat(64);
    assert_eq!(
        preview_keys(&[None, Some('a'), Some('b'), None, Some('c'), Some('d')]),
        [key('a'), key('b'), key('c')]
    );
    assert_eq!(preview_keys(&[]), Vec::<String>::new());
    assert_eq!(preview_keys(&[None, None]), Vec::<String>::new());
    assert_eq!(preview_keys(&[Some('a'), Some('a')]), [key('a'), key('a')]);
}

#[test]
fn a_composer_field_naming_several_people_lists_each_without_their_part() {
    let rows = vec![
        row(
            'a',
            Some("1"),
            "Będę chwalił",
            Some("Daniel Gardner; opr. Marcin Pospieszalski"),
            false,
        ),
        row(
            'b',
            Some("2"),
            "Anima Christi",
            Some("Marco Frisina; tekst: św. Tomasz z Akwinu"),
            false,
        ),
        row(
            'c',
            Some("3"),
            "Panis angelicus",
            Some("Marco Frisina"),
            false,
        ),
        row(
            'd',
            Some("4"),
            "Chwała i cześć",
            Some("sł. Mszał Rzymski; muz. Paweł Płoskoń"),
            false,
        ),
        row(
            'e',
            Some("5"),
            "Abba Ojcze",
            Some("sł. i muz. s. Emmanuela Gemza; sł. z Liturgii godzin"),
            false,
        ),
    ];
    let names: Vec<(String, usize)> = composers(&rows)
        .into_iter()
        .map(|c| (c.name, c.count))
        .collect();
    assert_eq!(
        names,
        [
            ("Daniel Gardner".to_owned(), 1),
            ("Marcin Pospieszalski".to_owned(), 1),
            ("Marco Frisina".to_owned(), 2),
            ("Mszał Rzymski".to_owned(), 1),
            ("Paweł Płoskoń".to_owned(), 1),
            ("s. Emmanuela Gemza".to_owned(), 1),
            ("św. Tomasz z Akwinu".to_owned(), 1),
        ]
    );
    let frisina = section_rows(
        &rows,
        &LibrarySection::Composer("marco frisina".to_owned()),
        &SectionContext::default(),
    );
    assert_eq!(
        frisina
            .iter()
            .map(|row| row.title.as_str())
            .collect::<Vec<_>>(),
        ["Anima Christi", "Panis angelicus"]
    );
}

/// Opens `keys` in turn, so Recent lists them newest first.
fn open_in_turn(model: &mut UiModel, keys: &str) {
    for key in keys.chars() {
        model
            .record_opened(&key.to_string().repeat(64))
            .expect("no file");
    }
}

fn composer_names(model: &UiModel) -> Vec<String> {
    model
        .filter_composers()
        .into_iter()
        .map(|composer| composer.name)
        .collect()
}

#[test]
fn recent_filters_by_section_and_composer_and_keeps_its_order() {
    let mut model = UiModel::new();
    take(&mut model, OperationEvent::LibraryLayout(Some(hymnal())));
    model.set_search_rows(hymns());
    open_in_turn(&mut model, "ebca");
    model
        .select_section(LibrarySection::Recent)
        .expect("no file");
    assert_eq!(visible(&model), "acbe");

    model.select_library_section(Some(1)).expect("no file");
    assert_eq!(model.library_section(), Some(1));
    assert_eq!(visible(&model), "cb", "only 101-200, newest first");
    assert_eq!(
        model.ui_prefs().library_section,
        None,
        "All's section stays its own"
    );

    model
        .select_composer_filter(Some("bach".to_owned()))
        .expect("no file");
    assert_eq!(visible(&model), "b", "the section and the composer combine");
    assert_eq!(model.section(), &LibrarySection::Recent, "still Recent");
    assert_eq!(model.composer_filter().as_deref(), Some("Bach"));

    model.select_composer_filter(None).expect("no file");
    assert_eq!(visible(&model), "cb");
    assert_eq!(model.composer_filter(), None);
}

#[test]
fn recent_and_favorites_filters_reset_when_the_view_changes() {
    let mut model = UiModel::new();
    take(&mut model, OperationEvent::LibraryLayout(Some(hymnal())));
    model.set_search_rows(hymns());
    open_in_turn(&mut model, "ebca");
    model
        .select_section(LibrarySection::Recent)
        .expect("no file");
    model.select_library_section(Some(1)).expect("no file");
    model
        .select_composer_filter(Some("Bach".to_owned()))
        .expect("no file");

    model
        .select_section(LibrarySection::Favorites)
        .expect("no file");
    assert_eq!(model.library_section(), None);
    assert_eq!(model.composer_filter(), None);
    model
        .select_section(LibrarySection::Recent)
        .expect("no file");
    assert_eq!(visible(&model), "acbe", "back to every recent score");
}

#[test]
fn favorites_filter_and_follow_the_sort() {
    let mut model = UiModel::new();
    take(&mut model, OperationEvent::LibraryLayout(Some(hymnal())));
    model.set_search_rows(hymns());
    for key in ['c', 'a', 'd'] {
        model
            .toggle_favorite(&key.to_string().repeat(64))
            .expect("no file");
    }
    model
        .select_section(LibrarySection::Favorites)
        .expect("no file");
    assert_eq!(visible(&model), "adc", "by number");

    model
        .set_score_sort(notae_app_core::ui_prefs::ScoreSort::Title)
        .expect("no file");
    assert_eq!(visible(&model), "acd", "Barka, Psalm 1, Zdrowaś");

    model.select_library_section(Some(0)).expect("no file");
    assert_eq!(visible(&model), "ad");
    model
        .select_composer_filter(Some("Gelineau".to_owned()))
        .expect("no file");
    assert_eq!(visible(&model), "", "no Gelineau among Pieśni");
}

#[test]
fn filter_lists_hold_only_what_the_view_has() {
    let mut model = UiModel::new();
    take(&mut model, OperationEvent::LibraryLayout(Some(hymnal())));
    model.set_search_rows(hymns());
    assert_eq!(model.filter_sections(), vec![0, 1], "All has every section");
    assert_eq!(composer_names(&model), ["Bach", "Gelineau"]);

    open_in_turn(&mut model, "ea");
    model
        .select_section(LibrarySection::Recent)
        .expect("no file");
    assert_eq!(model.filter_sections(), vec![0], "201 is in no section");
    assert_eq!(composer_names(&model), ["Bach"]);

    // Narrowing by one filter leaves the other's list whole.
    model.select_library_section(Some(0)).expect("no file");
    assert_eq!(composer_names(&model), ["Bach"]);
    assert_eq!(model.filter_sections(), vec![0]);
}

#[test]
fn a_composer_filter_on_all_opens_the_composers_scores() {
    let mut model = UiModel::new();
    take(&mut model, OperationEvent::LibraryLayout(Some(hymnal())));
    model.set_search_rows(hymns());
    model
        .select_composer_filter(Some("Gelineau".to_owned()))
        .expect("no file");
    assert_eq!(
        model.section(),
        &LibrarySection::Composer("Gelineau".to_owned())
    );
    assert_eq!(model.composer_filter().as_deref(), Some("Gelineau"));
    assert_eq!(model.filter_sections(), vec![0, 1], "as on All");
    model.select_composer_filter(None).expect("no file");
    assert_eq!(model.section(), &LibrarySection::All);
}

#[test]
fn set_cards_count_pieces_and_notes_apart() {
    let (store, _) = store_with(&[Some('a'), None, Some('b'), Some('c'), Some('d'), Some('e')]);
    let cards = set_cards(&store, notae_app_core::ui_prefs::SetsSort::Edited, &[], 20);
    assert_eq!(
        (cards[0].count, cards[0].pieces, cards[0].notes),
        (6, 5, 1),
        "the card counts what the open set's subtitle counts"
    );
}
