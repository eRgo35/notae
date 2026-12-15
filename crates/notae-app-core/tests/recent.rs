//! The recently opened scores and the Recent section.

use notae_app_core::recent::{RECENT_LIMIT, RecentEntry, RecentScores};
use notae_app_core::store_file::StoreFile;
use notae_app_core::ui::UiModel;
use notae_app_core::ui::browse::LibrarySection;
use notae_app_core::ui::search::SearchRow;

fn key(c: char) -> String {
    c.to_string().repeat(64)
}

fn row(c: char, title: &str) -> SearchRow {
    SearchRow {
        id: None,
        title: title.to_owned(),
        composer_or_artist: None,
        tags: Vec::new(),
        status: notae_app_core::text::RowStatus::Ready,
        relative_path: format!("{title}.pdf"),
        note_key: key(c),
        text_pending: false,
        title_origin: notae_domain::MetadataOrigin::Unset,
        composer_origin: notae_domain::MetadataOrigin::Unset,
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

#[test]
fn record_moves_key_to_front_without_duplicates() {
    let mut recent = RecentScores::default();
    recent.record_at(&key('a'), "", 1);
    recent.record_at(&key('b'), "", 1);
    recent.record_at(&key('a'), "", 1);
    assert_eq!(recent.keys(), [key('a'), key('b')]);
}

#[test]
fn trim_keeps_at_most_the_limit() {
    let mut recent = RecentScores::default();
    for index in 0..(RECENT_LIMIT + 5) {
        recent.record_at(&format!("{index:064x}"), "", 1);
    }
    recent.trim(RECENT_LIMIT);
    assert_eq!(recent.keys().len(), RECENT_LIMIT);
    assert_eq!(recent.keys()[0], format!("{:064x}", RECENT_LIMIT + 4));
}

#[test]
fn opening_25_scores_keeps_the_newest_20() {
    let mut recent = RecentScores::default();
    for index in 0..25 {
        recent.record_at(&format!("{index:064x}"), "", 1);
    }
    recent.trim(RECENT_LIMIT);
    assert_eq!(recent.keys().len(), 20);
    assert_eq!(recent.keys()[0], format!("{:064x}", 24));
    assert_eq!(recent.keys()[19], format!("{:064x}", 5));
}

#[test]
fn from_text_keeps_only_valid_unique_keys() {
    let text = format!(
        "{}\nnot-a-key\n\n{}\n{}\nABC\n",
        key('a'),
        key('b'),
        key('a')
    );
    assert_eq!(RecentScores::from_text(&text).keys(), [key('a'), key('b')]);
}

#[test]
fn save_then_load_round_trips_and_missing_file_is_empty() {
    let dir = tempfile::tempdir().expect("temp dir");
    let path = dir.path().join("recent.txt");
    assert!(
        RecentScores::load(&StoreFile::fs(&path).expect("store file"))
            .keys()
            .is_empty()
    );

    let mut recent = RecentScores::default();
    recent.record_at(&key('c'), "", 1);
    recent
        .save(&StoreFile::fs(&path).expect("store file"))
        .expect("save recent");
    assert_eq!(
        RecentScores::load(&StoreFile::fs(&path).expect("store file")).keys(),
        [key('c')]
    );
    assert!(!path.with_extension("tmp").exists());
}

#[test]
fn ui_model_records_opened_scores_and_filters_recent_section() {
    let dir = tempfile::tempdir().expect("temp dir");
    let mut model = UiModel::new();
    model.set_recent_path(dir.path().join("recent.txt"));
    model.set_search_rows(vec![row('a', "One"), row('b', "Two")]);
    model.record_opened(&key('b')).expect("record");
    model
        .select_section(LibrarySection::Recent)
        .expect("no preferences file to save");

    let titles: Vec<String> = model
        .visible_rows()
        .into_iter()
        .map(|row| row.title)
        .collect();
    assert_eq!(titles, ["Two"]);

    let reloaded = notae_app_core::recent::RecentScores::load(
        &StoreFile::fs(&dir.path().join("recent.txt")).expect("store file"),
    );
    assert_eq!(reloaded.keys(), [key('b')]);
}

#[test]
fn selection_is_dropped_when_the_row_disappears() {
    let mut model = UiModel::new();
    model.set_search_rows(vec![row('a', "One")]);
    model.select_note(Some(key('a')));
    assert_eq!(
        model.selected_row().map(|row| row.title),
        Some("One".to_owned())
    );

    model.set_search_rows(vec![row('b', "Two")]);
    assert!(model.selected_row().is_none());
}

#[test]
fn reads_key_only_lines_and_writes_paths() {
    let text = format!("{}\tOne.pdf\n{}\n", key('a'), key('b'));
    let recent = RecentScores::from_text(&text);
    assert_eq!(recent.keys(), [key('a'), key('b')]);
    assert_eq!(
        recent.to_text(),
        format!("{}\tOne.pdf\t0\n{}\t\t0\n", key('a'), key('b'))
    );
}

#[test]
fn old_file_reads_times_as_zero() {
    let text = format!("{}\tOne.pdf\n{}\n", key('a'), key('b'));
    let recent = RecentScores::from_text(&text);
    assert_eq!(
        recent.entries(),
        [
            RecentEntry {
                key: key('a'),
                path: "One.pdf".to_owned(),
                opened: 0,
            },
            RecentEntry {
                key: key('b'),
                path: String::new(),
                opened: 0,
            },
        ]
    );
}

#[test]
fn record_stamps_opened_and_trim_returns_dropped_keys() {
    let mut recent = RecentScores::default();
    recent.record_at(&key('a'), "One.pdf", 100);
    recent.record_at(&key('b'), "Two.pdf", 200);
    recent.record_at(&key('c'), "", 300);
    recent.record_at(&key('a'), "", 400);
    assert_eq!(
        recent.entries(),
        [
            RecentEntry {
                key: key('a'),
                path: "One.pdf".to_owned(),
                opened: 400,
            },
            RecentEntry {
                key: key('c'),
                path: String::new(),
                opened: 300,
            },
            RecentEntry {
                key: key('b'),
                path: "Two.pdf".to_owned(),
                opened: 200,
            },
        ]
    );
    let reloaded = RecentScores::from_text(&recent.to_text());
    assert_eq!(reloaded, recent);

    assert_eq!(recent.trim(1), [key('c'), key('b')]);
    assert_eq!(recent.keys(), [key('a')]);
    assert!(recent.trim(1).is_empty());
}

#[test]
fn relink_follows_a_changed_pdf_by_path() {
    let mut recent = RecentScores::default();
    recent.record_at(&key('a'), "One.pdf", 1);
    recent.record_at(&key('c'), "Three.pdf", 1);
    let library = [
        (key('b'), "One.pdf".to_owned()),
        (key('c'), "Three.pdf".to_owned()),
    ];
    assert!(recent.relink(&library));
    assert_eq!(recent.keys(), [key('c'), key('b')]);
    assert_eq!(
        recent.to_text(),
        format!("{}\tThree.pdf\t1\n{}\tOne.pdf\t1\n", key('c'), key('b'))
    );
    assert!(!recent.relink(&library));
}

#[test]
fn relink_drops_a_repeat_and_keeps_unknown_paths() {
    let mut recent = RecentScores::default();
    recent.record_at(&key('d'), "Gone.pdf", 1);
    recent.record_at(&key('a'), "One.pdf", 1);
    recent.record_at(&key('b'), "One.pdf", 1);
    let library = [(key('b'), "One.pdf".to_owned())];
    assert!(recent.relink(&library));
    assert_eq!(recent.keys(), [key('b'), key('d')]);
}

#[test]
fn ui_model_keeps_a_score_in_recent_when_its_pdf_changes() {
    let dir = tempfile::tempdir().expect("temp dir");
    let path = dir.path().join("recent.txt");
    let mut model = UiModel::new();
    model.set_recent_path(path.clone());
    model.set_search_rows(vec![row('a', "One")]);
    model.record_opened(&key('a')).expect("record");

    // A rescan finds new bytes at the same path.
    model.set_search_rows(vec![row('b', "One")]);
    assert_eq!(model.recent(), [key('b')]);
    assert_eq!(
        RecentScores::load(&StoreFile::fs(&path).expect("store file")).keys(),
        [key('b')]
    );
}

#[test]
fn a_two_column_line_keeps_a_path_with_a_tab() {
    let text = format!("{}\tHymns\t2.pdf\n", key('a'));
    let recent = RecentScores::from_text(&text);
    assert_eq!(
        recent.entries(),
        [RecentEntry {
            key: key('a'),
            path: "Hymns\t2.pdf".to_owned(),
            opened: 0,
        }]
    );
}
