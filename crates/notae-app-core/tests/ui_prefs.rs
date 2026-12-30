//! The UI preferences file and the choices the UI model restores from it.

use notae_app_core::sets::{SetFields, SetStore};
use notae_app_core::store_file::StoreFile;
use notae_app_core::ui::UiModel;
use notae_app_core::ui::browse::LibrarySection;
use notae_app_core::ui::search::SearchRow;
use notae_app_core::ui_prefs::{
    LibraryView, OpenScoresIn, ScoreSort, SetsSort, UiPrefs, VersionChoice, ViewerLayout,
    ViewerPages, ViewerScale,
};

#[test]
fn defaults_are_grid_portrait_collapsed_landscape_expanded() {
    let prefs = UiPrefs::default();
    assert_eq!(prefs.library_view, LibraryView::Grid);
    assert!(prefs.sidebar_collapsed_portrait);
    assert!(!prefs.sidebar_collapsed_landscape);
    assert_eq!(UiPrefs::from_text(""), prefs);
}

#[test]
fn portrait_choice_does_not_change_landscape() {
    let prefs = UiPrefs::from_text("sidebar_collapsed_portrait=false\n");
    assert!(!prefs.sidebar_collapsed_portrait);
    assert!(!prefs.sidebar_collapsed_landscape);
}

#[test]
fn unknown_view_does_not_discard_valid_sidebar_choice() {
    let prefs = UiPrefs::from_text("library_view=unknown\nsidebar_collapsed_landscape=true\n");
    assert_eq!(prefs.library_view, LibraryView::Grid);
    assert!(prefs.sidebar_collapsed_landscape);
}

#[test]
fn invalid_booleans_and_noise_default_individually() {
    let prefs = UiPrefs::from_text(
        "library_view=list\nsidebar_collapsed_portrait=maybe\nnot a pair\n=\nfuture_key=1\nsidebar_collapsed_landscape=true\n",
    );
    assert_eq!(prefs.library_view, LibraryView::List);
    assert!(
        prefs.sidebar_collapsed_portrait,
        "invalid value keeps its default"
    );
    assert!(prefs.sidebar_collapsed_landscape);
}

#[test]
fn whitespace_and_crlf_are_tolerated_and_last_valid_entry_wins() {
    let prefs =
        UiPrefs::from_text(" library_view = list \r\nlibrary_view=grid\r\nlibrary_view=bogus\r\n");
    assert_eq!(prefs.library_view, LibraryView::Grid);
}

#[test]
fn text_round_trips_every_combination() {
    for view in [LibraryView::Grid, LibraryView::List, LibraryView::Relaxed] {
        for portrait in [false, true] {
            for landscape in [false, true] {
                let prefs = UiPrefs {
                    library_view: view,
                    sidebar_collapsed_portrait: portrait,
                    sidebar_collapsed_landscape: landscape,
                    ..UiPrefs::default()
                };
                assert_eq!(UiPrefs::from_text(&prefs.to_text()), prefs);
            }
        }
    }
}

#[test]
fn score_sort_library_section_and_relaxed_view_round_trip() {
    let prefs = UiPrefs::from_text("score_sort=title\nlibrary_section=1\nlibrary_view=relaxed\n");
    assert_eq!(prefs.score_sort, ScoreSort::Title);
    assert_eq!(prefs.library_section, Some(1));
    assert_eq!(prefs.library_view, LibraryView::Relaxed);
    assert_eq!(UiPrefs::from_text(&prefs.to_text()), prefs);

    let defaults = UiPrefs::default();
    assert_eq!(defaults.score_sort, ScoreSort::Number);
    assert_eq!(defaults.library_section, None);
    assert_eq!(UiPrefs::from_text(&defaults.to_text()), defaults);

    let unknown = UiPrefs::from_text("score_sort=composer\nlibrary_section=first\n");
    assert_eq!(unknown.score_sort, ScoreSort::Number);
    assert_eq!(unknown.library_section, None);
}

#[test]
fn sets_sort_round_trips() {
    let prefs = UiPrefs::from_text("sets_sort=name\n");
    assert_eq!(prefs.sets_sort, SetsSort::Name);
    assert_eq!(UiPrefs::from_text(&prefs.to_text()), prefs);
    let dated = UiPrefs::from_text("sets_sort=date\n");
    assert_eq!(dated.sets_sort, SetsSort::Date);
    assert_eq!(UiPrefs::from_text(&dated.to_text()), dated);
    assert_eq!(UiPrefs::default().sets_sort, SetsSort::Edited);
    assert_eq!(
        UiPrefs::from_text("sets_sort=size\n").sets_sort,
        SetsSort::Edited
    );

    let dir = tempfile_dir("sets-sort");
    let path = dir.join("ui-prefs.txt");
    let mut model = UiModel::new();
    model.set_ui_prefs_path(path.clone());
    model.set_sets_sort(SetsSort::Date).expect("saved");
    let mut restarted = UiModel::new();
    restarted.set_ui_prefs_path(path);
    assert_eq!(restarted.ui_prefs().sets_sort, SetsSort::Date);
    let _ = std::fs::remove_dir_all(dir);
}

#[test]
fn model_persists_score_sort_and_library_section() {
    let dir = tempfile_dir("sort-section");
    let path = dir.join("ui-prefs.txt");
    let mut model = UiModel::new();
    model.set_ui_prefs_path(path.clone());
    model.set_score_sort(ScoreSort::Title).expect("saved");
    model.select_library_section(Some(2)).expect("saved");

    let mut restarted = UiModel::new();
    restarted.set_ui_prefs_path(path);
    assert_eq!(restarted.ui_prefs().score_sort, ScoreSort::Title);
    assert_eq!(restarted.ui_prefs().library_section, Some(2));
    let _ = std::fs::remove_dir_all(dir);
}

#[test]
fn save_then_load_keeps_list_mode_and_both_orientation_choices() {
    let dir = tempfile_dir("round-trip");
    let path = dir.join("ui-prefs.txt");
    let prefs = UiPrefs {
        library_view: LibraryView::List,
        sidebar_collapsed_portrait: false,
        sidebar_collapsed_landscape: true,
        ..UiPrefs::default()
    };
    prefs
        .save(&StoreFile::fs(&path).expect("store file"))
        .expect("preferences are saved");
    assert_eq!(
        UiPrefs::load(&StoreFile::fs(&path).expect("store file")),
        prefs
    );
    assert!(
        !path.with_extension("tmp").exists(),
        "the temporary file is renamed away"
    );
    let _ = std::fs::remove_dir_all(dir);
}

#[test]
fn missing_or_unreadable_files_load_defaults() {
    let dir = tempfile_dir("missing");
    assert_eq!(
        UiPrefs::load(&StoreFile::fs(&dir.join("absent.txt")).expect("store file")),
        UiPrefs {
            viewer_hint_shown: true,
            ..UiPrefs::default()
        },
        "a new install never sees the viewer hint"
    );
    // A directory in place of the file is unreadable.
    assert_eq!(
        UiPrefs::load(&StoreFile::fs(&dir).expect("store file")),
        UiPrefs::default()
    );
    let _ = std::fs::remove_dir_all(dir);
}

#[test]
fn corrupt_bytes_load_defaults() {
    let dir = tempfile_dir("corrupt");
    let path = dir.join("ui-prefs.txt");
    std::fs::write(&path, [0xff, 0xfe, 0x00, 0x9f]).expect("fixture written");
    assert_eq!(
        UiPrefs::load(&StoreFile::fs(&path).expect("store file")),
        UiPrefs::default()
    );
    let _ = std::fs::remove_dir_all(dir);
}

#[test]
fn save_failure_is_reported_and_leaves_the_value_with_the_caller() {
    let dir = tempfile_dir("failure");
    // A directory where the file belongs cannot be replaced.
    let blocked = dir.join("ui-prefs.txt");
    std::fs::create_dir(&blocked).expect("blocking directory");
    let prefs = UiPrefs {
        library_view: LibraryView::List,
        ..UiPrefs::default()
    };
    assert!(
        prefs
            .save(&StoreFile::fs(&blocked).expect("store file"))
            .is_err()
    );
    assert_eq!(prefs.library_view, LibraryView::List);
    let _ = std::fs::remove_dir_all(dir);
}

#[test]
fn model_persists_user_changes_and_a_restart_restores_them() {
    let dir = tempfile_dir("model");
    let path = dir.join("ui-prefs.txt");
    let mut model = UiModel::new();
    model.set_ui_prefs_path(path.clone());
    assert_eq!(
        model.ui_prefs(),
        &UiPrefs {
            viewer_hint_shown: true,
            ..UiPrefs::default()
        }
    );
    assert!(!path.exists(), "loading alone writes nothing");

    model.set_library_view(LibraryView::List).expect("saved");
    model.set_sidebar_collapsed(true, false).expect("saved");

    let mut restarted = UiModel::new();
    restarted.set_ui_prefs_path(path.clone());
    let prefs = restarted.ui_prefs();
    assert_eq!(prefs.library_view, LibraryView::List);
    assert!(
        !prefs.sidebar_collapsed_portrait,
        "portrait choice restored"
    );
    assert!(
        !prefs.sidebar_collapsed_landscape,
        "landscape keeps its own default"
    );

    restarted.set_sidebar_collapsed(false, true).expect("saved");
    let mut third = UiModel::new();
    third.set_ui_prefs_path(path);
    assert!(!third.ui_prefs().sidebar_collapsed_portrait);
    assert!(third.ui_prefs().sidebar_collapsed_landscape);
    let _ = std::fs::remove_dir_all(dir);
}

#[test]
fn unchanged_choices_do_not_rewrite_the_file() {
    let dir = tempfile_dir("unchanged");
    let path = dir.join("ui-prefs.txt");
    let mut model = UiModel::new();
    model.set_ui_prefs_path(path.clone());
    model.set_sidebar_collapsed(true, true).expect("no-op");
    assert!(!path.exists());
    let _ = std::fs::remove_dir_all(dir);
}

#[test]
fn model_keeps_the_choice_when_saving_fails() {
    let dir = tempfile_dir("model-failure");
    let mut model = UiModel::new();
    // A directory where the file belongs cannot be replaced.
    std::fs::create_dir(dir.join("ui-prefs.txt")).expect("blocking directory");
    model.set_ui_prefs_path(dir.join("ui-prefs.txt"));
    assert!(model.set_library_view(LibraryView::List).is_err());
    assert_eq!(model.ui_prefs().library_view, LibraryView::List);
    assert!(model.set_sidebar_collapsed(true, false).is_err());
    assert!(!model.ui_prefs().sidebar_collapsed_portrait);
    let _ = std::fs::remove_dir_all(dir);
}

#[test]
fn section_round_trips() {
    assert_eq!(UiPrefs::default().section, "all");
    let prefs = UiPrefs::from_text("section=set:0123456789abcdef\n");
    assert_eq!(prefs.section, "set:0123456789abcdef");
    assert_eq!(UiPrefs::from_text(&prefs.to_text()), prefs);

    // Through the model: the section on display survives a restart.
    let dir = tempfile_dir("section");
    let path = dir.join("ui-prefs.txt");
    let mut model = UiModel::new();
    model.set_ui_prefs_path(path.clone());
    model.select_section(LibrarySection::Sets).expect("saved");
    let mut restarted = UiModel::new();
    restarted.set_ui_prefs_path(path);
    assert_eq!(restarted.section(), &LibrarySection::Sets);
    let _ = std::fs::remove_dir_all(dir);
}

#[test]
fn missing_set_falls_back_to_sets() {
    let dir = tempfile_dir("missing-set");
    let sets_path = dir.join("sets.json");
    let prefs_path = dir.join("ui-prefs.txt");
    let mut store = SetStore::default();
    let kept = store.create(
        SetFields {
            name: "Wszystkich Świętych".to_owned(),
            date: None,
            notes: None,
        },
        10,
    );
    store
        .save(&StoreFile::fs(&sets_path).expect("store file"))
        .expect("sets are saved");

    // The open set still exists: Notae comes back to it.
    std::fs::write(&prefs_path, format!("section=set:{kept}\n")).expect("prefs are written");
    let mut model = UiModel::new();
    model.set_sets_path(sets_path.clone());
    model.set_ui_prefs_path(prefs_path.clone());
    assert_eq!(model.section(), &LibrarySection::Set(kept));

    // The set was deleted while Notae was closed: the list of sets, not a blank screen.
    std::fs::write(&prefs_path, "section=set:ffffffffffffffff\n").expect("prefs are written");
    let mut model = UiModel::new();
    model.set_sets_path(sets_path);
    model.set_ui_prefs_path(prefs_path);
    assert_eq!(model.section(), &LibrarySection::Sets);
    let _ = std::fs::remove_dir_all(dir);
}

fn row(composer: &str) -> SearchRow {
    SearchRow {
        id: None,
        title: "Pavane".to_owned(),
        composer_or_artist: Some(composer.to_owned()),
        tags: Vec::new(),
        status: notae_app_core::text::RowStatus::Ready,
        relative_path: "Pavane.pdf".to_owned(),
        note_key: "d".repeat(64),
        text_pending: false,
        title_origin: notae_domain::MetadataOrigin::FilenameDerived,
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
fn persisted_composer_waits_for_rows_before_falling_back_to_all() {
    let dir = tempfile_dir("composer");
    let path = dir.join("ui-prefs.txt");
    std::fs::write(&path, "section=composer:Gabriel Fauré\n").expect("prefs are written");
    let mut model = UiModel::new();
    model.set_ui_prefs_path(path);
    let faure = LibrarySection::Composer("Gabriel Fauré".to_owned());
    assert_eq!(model.section(), &faure, "rows load later; keep the choice");
    model.set_search_rows(Vec::new());
    assert_eq!(model.section(), &faure, "an empty library proves nothing");
    model.set_search_rows(vec![row("gabriel fauré")]);
    assert_eq!(model.section(), &faure, "matched case-insensitively");
    model.set_search_rows(vec![row("Claude Debussy")]);
    assert_eq!(model.section(), &LibrarySection::All);
    let _ = std::fs::remove_dir_all(dir);
}

#[test]
fn the_default_layout_follows_the_window_until_one_is_chosen() {
    let dir = tempfile_dir("window-default");
    let path = dir.join("ui-prefs.txt");
    let mut model = UiModel::new();
    model.set_ui_prefs_path(path.clone());
    assert_eq!(
        model.library_view(),
        LibraryView::Grid,
        "Normal before the window is known"
    );
    model.set_compact_window(false);
    assert_eq!(
        model.library_view(),
        LibraryView::Relaxed,
        "Relaxed from 600 dp"
    );
    model.set_compact_window(true);
    assert_eq!(
        model.library_view(),
        LibraryView::Grid,
        "Normal below 600 dp"
    );
    assert!(!path.exists(), "the window is not a choice");

    // Picking the layout the window shows still makes it the user's: it no longer follows the window.
    model.set_library_view(LibraryView::Grid).expect("saved");
    model.set_compact_window(false);
    assert_eq!(model.library_view(), LibraryView::Grid);

    let mut restarted = UiModel::new();
    restarted.set_ui_prefs_path(path);
    restarted.set_compact_window(false);
    assert_eq!(
        restarted.library_view(),
        LibraryView::Grid,
        "the choice is kept"
    );
    restarted
        .set_library_view(LibraryView::Grid)
        .expect("no-op");
    let _ = std::fs::remove_dir_all(dir);
}

#[test]
fn a_saved_compact_or_relaxed_counts_as_chosen_and_a_saved_normal_does_not() {
    // Files written before the choice was recorded hold library_view=grid whether or not it was picked.
    for (text, chosen) in [
        ("library_view=grid\n", false),
        ("library_view=list\n", true),
        ("library_view=relaxed\n", true),
        ("library_view=grid\nlibrary_view_chosen=true\n", true),
        ("library_view=relaxed\nlibrary_view_chosen=false\n", false),
        ("", false),
    ] {
        assert_eq!(
            UiPrefs::from_text(text).library_view_chosen,
            chosen,
            "{text:?}"
        );
    }
    let prefs = UiPrefs {
        library_view_chosen: true,
        ..UiPrefs::default()
    };
    assert_eq!(UiPrefs::from_text(&prefs.to_text()), prefs);
}

fn tempfile_dir(name: &str) -> std::path::PathBuf {
    let dir = std::env::temp_dir().join(format!("notae-ui-prefs-{name}-{}", std::process::id()));
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).expect("temporary directory is created");
    dir
}

#[test]
fn selection_round_trips_and_clears_with_the_section() {
    assert_eq!(UiPrefs::default().selection, None);
    let prefs = UiPrefs::from_text("selection=5ec59ebd6fcc5c77\n");
    assert_eq!(prefs.selection.as_deref(), Some("5ec59ebd6fcc5c77"));
    assert_eq!(UiPrefs::from_text(&prefs.to_text()), prefs);
    assert_eq!(UiPrefs::from_text("selection=\n").selection, None);

    // Through the model: the selection is kept until the rows prove it gone.
    let dir = tempfile_dir("selection");
    let path = dir.join("ui-prefs.txt");
    let mut model = UiModel::new();
    model.set_ui_prefs_path(path.clone());
    model.select_note(Some("5ec59ebd6fcc5c77".to_owned()));
    assert_eq!(
        UiPrefs::load(&StoreFile::fs(&path).expect("store file"))
            .selection
            .as_deref(),
        Some("5ec59ebd6fcc5c77")
    );
    model.select_section(LibrarySection::Sets).expect("saved");
    assert_eq!(
        UiPrefs::load(&StoreFile::fs(&path).expect("store file")).selection,
        None,
        "a new section closes the details"
    );
    let _ = std::fs::remove_dir_all(dir);
}

#[test]
fn open_scores_in_defaults_to_notae_for_old_prefs() {
    let prefs = UiPrefs::from_text("library_view=list\nsection=all\n");
    assert_eq!(prefs.open_scores_in, OpenScoresIn::Notae);
}

#[test]
fn prefs_round_trip_viewer_fields() {
    let prefs = UiPrefs {
        open_scores_in: OpenScoresIn::SystemApp,
        viewer_hint_shown: true,
        stylus_seen: true,
        ..UiPrefs::default()
    };
    assert_eq!(UiPrefs::from_text(&prefs.to_text()), prefs);
}

#[test]
fn hint_is_due_after_an_update_not_on_a_new_install() {
    let dir = tempfile::tempdir().expect("temp dir");
    assert!(
        UiPrefs::load(&StoreFile::fs(&dir.path().join("missing")).expect("store file"))
            .viewer_hint_shown
    );
    std::fs::write(dir.path().join("old"), "section=all\n").expect("write");
    assert!(
        !UiPrefs::load(&StoreFile::fs(&dir.path().join("old")).expect("store file"))
            .viewer_hint_shown
    );
}

#[test]
fn viewer_look_defaults_to_auto_for_old_prefs() {
    let prefs = UiPrefs::from_text("section=all\n");
    assert_eq!(
        (prefs.viewer_layout, prefs.viewer_pages, prefs.viewer_scale),
        (ViewerLayout::Auto, ViewerPages::Auto, ViewerScale::Auto)
    );
}

#[test]
fn viewer_look_round_trips() {
    let prefs = UiPrefs {
        viewer_layout: ViewerLayout::Scroll,
        viewer_pages: ViewerPages::Two,
        viewer_scale: ViewerScale::Percent { value: 125 },
        ..UiPrefs::default()
    };
    assert_eq!(UiPrefs::from_text(&prefs.to_text()), prefs);
    for scale in [
        ViewerScale::FitPage,
        ViewerScale::FitWidth,
        ViewerScale::FitHeight,
    ] {
        let prefs = UiPrefs {
            viewer_scale: scale,
            ..UiPrefs::default()
        };
        assert_eq!(UiPrefs::from_text(&prefs.to_text()).viewer_scale, scale);
    }
}

#[test]
fn bad_viewer_values_fall_back_to_auto() {
    let prefs =
        UiPrefs::from_text("viewer_layout=sideways\nviewer_scale=9000\nviewer_pages=three\n");
    assert_eq!(prefs.viewer_scale, ViewerScale::Auto);
    assert_eq!(prefs.viewer_layout, ViewerLayout::Auto);
    assert_eq!(prefs.viewer_pages, ViewerPages::Auto);
}

#[test]
fn notation_size_round_trips_and_is_65_percent_by_default() {
    assert_eq!(UiPrefs::default().notation_size, 65);
    let big = UiPrefs {
        notation_size: 125,
        ..UiPrefs::default()
    };
    assert!(big.to_text().contains("notation_size=125\n"));
    assert_eq!(UiPrefs::from_text(&big.to_text()), big);
    for text in [
        "",
        "notation_size=big\n",
        "notation_size=0\n",
        "notation_size=9000\n",
    ] {
        assert_eq!(UiPrefs::from_text(text).notation_size, 65, "{text:?}");
    }
}

#[test]
fn draw_colors_round_trip_and_are_black_and_yellow_by_default() {
    let blue = UiPrefs {
        pen_color: 0xFF1E_5FD8,
        highlighter_color: 0x668B_E28F,
        ..UiPrefs::default()
    };
    assert_eq!(UiPrefs::from_text(&blue.to_text()), blue);
    for text in ["", "pen_color=red\nhighlighter_color=\n"] {
        let prefs = UiPrefs::from_text(text);
        assert_eq!(prefs.pen_color, 0xFF00_0000, "{text:?}");
        assert_eq!(prefs.highlighter_color, 0x66FF_EB3B, "{text:?}");
    }
}

#[test]
fn edge_taps_round_trip_and_are_on_by_default() {
    let off = UiPrefs {
        edge_taps: false,
        ..UiPrefs::default()
    };
    assert!(off.to_text().contains("edge_taps=false\n"));
    assert_eq!(UiPrefs::from_text(&off.to_text()), off);
    for text in ["", "edge_taps=maybe\n", "edge_taps=true\n"] {
        assert!(UiPrefs::from_text(text).edge_taps, "{text:?}");
    }
}

#[test]
fn white_paper_round_trips_and_is_off_by_default() {
    let on = UiPrefs {
        white_paper: true,
        ..UiPrefs::default()
    };
    assert!(on.to_text().contains("white_paper=true\n"));
    assert_eq!(UiPrefs::from_text(&on.to_text()), on);
    for text in ["", "white_paper=maybe\n", "white_paper=false\n"] {
        assert!(!UiPrefs::from_text(text).white_paper, "{text:?}");
    }
}

#[test]
fn native_notation_round_trips_and_is_off_by_default() {
    let on = UiPrefs {
        native_notation: true,
        ..UiPrefs::default()
    };
    assert!(on.to_text().contains("native_notation=true\n"));
    assert_eq!(UiPrefs::from_text(&on.to_text()), on);
    for text in ["", "native_notation=maybe\n", "native_notation=false\n"] {
        assert!(!UiPrefs::from_text(text).native_notation, "{text:?}");
    }
}

#[test]
fn viewer_version_round_trips_and_falls_back() {
    for choice in [
        VersionChoice::All,
        VersionChoice::Named {
            name: "Chorał".to_owned(),
        },
        VersionChoice::Named {
            name: "a=b \\ c\nd".to_owned(),
        },
    ] {
        let prefs = UiPrefs {
            viewer_version: Some(choice),
            ..UiPrefs::default()
        };
        let text = prefs.to_text();
        assert_eq!(
            text.lines().count(),
            UiPrefs::default().to_text().lines().count()
        );
        assert_eq!(UiPrefs::from_text(&text), prefs, "{text}");
    }
    assert!(UiPrefs::default().to_text().contains("viewer_version=\n"));
    for text in [
        "section=all\n",
        "viewer_version=junk\n",
        "viewer_version=name:\n",
    ] {
        assert_eq!(UiPrefs::from_text(text).viewer_version, None, "{text}");
    }
    // The choice of 0.17.0 is not carried over.
    assert_eq!(
        UiPrefs::from_text("viewer_notation=all\n").viewer_version,
        None
    );
}

#[test]
fn language_round_trips_in_ui_prefs() {
    for tag in ["", "en", "pl"] {
        let prefs = UiPrefs {
            language: tag.to_owned(),
            settings_modified: 1_700_000_000_123,
            ..UiPrefs::default()
        };
        assert_eq!(UiPrefs::from_text(&prefs.to_text()), prefs);
    }
    let old = UiPrefs::from_text("library_view=list\n");
    assert_eq!(old.language, "");
    assert_eq!(old.settings_modified, 0);
    assert_eq!(UiPrefs::from_text("language=de\n").language, "");
}

#[test]
fn settings_actions_stamp_settings_modified() {
    let start = notae_app_core::clock::unix_now_ms();
    let stamped = |model: &UiModel| model.ui_prefs().settings_modified >= start;

    let mut model = UiModel::new();
    model
        .set_open_scores_in(OpenScoresIn::SystemApp)
        .expect("no file to save");
    assert!(stamped(&model));

    let mut model = UiModel::new();
    model
        .set_viewer_version(VersionChoice::All)
        .expect("no file to save");
    assert!(stamped(&model));

    let mut model = UiModel::new();
    model.set_native_notation(true).expect("no file to save");
    assert!(stamped(&model));

    let mut model = UiModel::new();
    model
        .set_library_view(LibraryView::List)
        .expect("no file to save");
    assert_eq!(
        model.ui_prefs().settings_modified,
        0,
        "the library layout is not synced"
    );
}

#[test]
fn tour_shown_round_trips_and_defaults_to_false() {
    let prefs = UiPrefs {
        tour_shown: true,
        ..UiPrefs::default()
    };
    assert_eq!(UiPrefs::from_text(&prefs.to_text()), prefs);
    assert!(UiPrefs::from_text(&prefs.to_text()).tour_shown);
    assert!(
        !UiPrefs::from_text("section=all\n").tour_shown,
        "a prefs file without the key is due the tour"
    );
}

#[test]
fn the_own_order_of_the_sets_and_the_folded_archive_are_kept() {
    let prefs = UiPrefs {
        sets_sort: SetsSort::Custom,
        sets_order: vec!["b".to_owned(), "a,\n\"=".to_owned()],
        sets_archive_collapsed: true,
        ..UiPrefs::default()
    };
    assert_eq!(UiPrefs::from_text(&prefs.to_text()), prefs);
}
