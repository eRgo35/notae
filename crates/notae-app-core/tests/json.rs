//! The snapshot, actions and effects as JSON, as the web's Worker exchanges them.

#[path = "support/fake_platform.rs"]
mod fake_platform;

use std::sync::Arc;

use fake_platform::FakePlatform;
use notae_app_core::api::{Action, CoreListener, Driver, Effect, NotaeCore, SearchScope, Snapshot};
use notae_app_core::data_files::FsDataFiles;
use notae_app_core::ui_prefs::{ScoreSort, SetsSort, ViewerLayout, ViewerPages, ViewerScale};
use serde_json::json;

struct Silent;

impl CoreListener for Silent {
    fn on_snapshot(&self, _snapshot: Snapshot) {}

    fn on_effect(&self, _effect: Effect) {}
}

fn action(text: &str) -> Action {
    serde_json::from_str(text).expect("the action parses")
}

#[test]
fn a_snapshot_serializes_with_tagged_enums() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let files = Arc::new(FsDataFiles::new(dir.path().to_path_buf()).expect("data files"));
    let core = NotaeCore::with_data(
        files,
        dir.path()
            .join("index.sqlite")
            .to_string_lossy()
            .into_owned(),
        Driver::Pump,
        Arc::new(FakePlatform::default()),
        Arc::new(Silent),
    );

    let value = serde_json::to_value(core.snapshot()).expect("the snapshot serializes");

    assert_eq!(
        value["screen"],
        json!({"type": "Setup", "setup": {"type": "Unconfigured"}})
    );
    assert_eq!(value["rows"], json!([]));
    assert_eq!(value["layout"]["library_view"], json!("Grid"));
    assert_eq!(value["layout"]["score_sort"], json!("Number"));
    assert_eq!(value["layout"]["sets_sort"], json!("Edited"));
    assert_eq!(value["library_section"], json!(null));
    assert_eq!(value["show_tour"], json!(false));

    // Until a layout is chosen, it follows the window: Relaxed from 600 dp, Normal below.
    core.dispatch(action(r#"{"type":"SetCompactWindow","compact":false}"#));
    let value = serde_json::to_value(core.snapshot()).expect("the snapshot serializes");
    assert_eq!(value["layout"]["library_view"], json!("Relaxed"));
    core.dispatch(action(r#"{"type":"SetCompactWindow","compact":true}"#));
    let value = serde_json::to_value(core.snapshot()).expect("the snapshot serializes");
    assert_eq!(value["layout"]["library_view"], json!("Grid"));

    core.dispatch(action(r#"{"type":"SetScoreSort","sort":"Title"}"#));
    core.dispatch(action(r#"{"type":"SetLibraryView","view":"Relaxed"}"#));
    let value = serde_json::to_value(core.snapshot()).expect("the snapshot serializes");
    assert_eq!(value["layout"]["score_sort"], json!("Title"));
    assert_eq!(value["layout"]["library_view"], json!("Relaxed"));

    core.dispatch(action(r#"{"type":"SetSetsSort","sort":"Date"}"#));
    let value = serde_json::to_value(core.snapshot()).expect("the snapshot serializes");
    assert_eq!(value["layout"]["sets_sort"], json!("Date"));
}

#[test]
fn actions_parse_from_json() {
    assert_eq!(
        action(r#"{"type":"SearchChanged","query":"lodz"}"#),
        Action::SearchChanged {
            query: "lodz".into()
        }
    );
    assert_eq!(action(r#"{"type":"Rescan"}"#), Action::Rescan);
    assert_eq!(action(r#"{"type":"TourFinished"}"#), Action::TourFinished);
    assert_eq!(action(r#"{"type":"ShowTour"}"#), Action::ShowTour);
    assert_eq!(
        action(r#"{"type":"SetScoreSort","sort":"Title"}"#),
        Action::SetScoreSort {
            sort: ScoreSort::Title
        }
    );
    assert_eq!(
        action(r#"{"type":"SetSetsSort","sort":"Name"}"#),
        Action::SetSetsSort {
            sort: SetsSort::Name
        }
    );
    assert_eq!(
        action(r#"{"type":"SortSet","set_id":"s","by":"Title"}"#),
        Action::SortSet {
            set_id: "s".to_owned(),
            by: ScoreSort::Title
        }
    );
    assert_eq!(
        action(r#"{"type":"AddScoresToSet","set_id":"s","note_keys":["a","b"]}"#),
        Action::AddScoresToSet {
            set_id: "s".to_owned(),
            note_keys: vec!["a".to_owned(), "b".to_owned()]
        }
    );
    assert_eq!(
        action(r#"{"type":"ShareScores","note_keys":["a"]}"#),
        Action::ShareScores {
            note_keys: vec!["a".to_owned()]
        }
    );
    assert_eq!(
        action(r#"{"type":"SelectLibrarySection","index":1}"#),
        Action::SelectLibrarySection { index: Some(1) }
    );
    assert_eq!(
        action(r#"{"type":"SelectLibrarySection","index":null}"#),
        Action::SelectLibrarySection { index: None }
    );
    assert_eq!(
        action(r#"{"type":"SelectComposerFilter","name":"Bach"}"#),
        Action::SelectComposerFilter {
            name: Some("Bach".to_owned())
        }
    );
    assert_eq!(
        action(r#"{"type":"SearchScopeChanged","scope":"Titles"}"#),
        Action::SearchScopeChanged {
            scope: SearchScope::Titles
        }
    );
    assert_eq!(
        action(
            r#"{"type":"SetViewerLook","layout":"Pages","pages":"One","scale":{"type":"Percent","value":150}}"#
        ),
        Action::SetViewerLook {
            layout: ViewerLayout::Pages,
            pages: ViewerPages::One,
            scale: ViewerScale::Percent { value: 150 },
        }
    );
}

#[test]
fn effects_serialize_with_tagged_enums() {
    assert_eq!(
        serde_json::to_value(Effect::OpenUrl { url: "u".into() }).expect("serializes"),
        json!({"type": "OpenUrl", "url": "u"})
    );
}
