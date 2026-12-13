//! `WebApp`, the plain-Rust app object the wasm bindings wrap, over a prepared library.

use std::path::PathBuf;

use notae_web::app::WebApp;
use serde_json::Value;

const SHA_AVE: &str = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
const SHA_KYRIE: &str = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

struct Opened {
    _dir: tempfile::TempDir,
    app: WebApp,
}

fn open() -> Opened {
    let dir = tempfile::tempdir().expect("temporary directory");
    let path = |name: &str| dir.path().join(name).to_string_lossy().into_owned();
    let app = WebApp::open(&path("data.sqlite"), &path("index.sqlite")).expect("opened");
    Opened { _dir: dir, app }
}

fn pump_to_idle(app: &WebApp) {
    for _ in 0..1000 {
        if !app.pump() {
            return;
        }
    }
    panic!("the core was still busy after 1000 pumps");
}

/// A web app that opened a prepared library of two PDFs and scanned it.
fn scanned() -> Opened {
    let opened = open();
    let manifest = serde_json::json!({
        "version": 1,
        "dir": "gen-1",
        "files": [
            { "path": "Ave Maria.pdf", "size": 3, "crc32": 1, "modified_millis": null, "sha256": SHA_AVE },
            { "path": "sub/Kyrie.pdf", "size": 5, "crc32": 2, "modified_millis": 1_700_000_000_000_i64, "sha256": SHA_KYRIE },
        ],
    });
    opened
        .app
        .set_library(&manifest.to_string(), None)
        .expect("a valid manifest");
    opened.app.library_root_picked("Samples".to_owned());
    pump_to_idle(&opened.app);
    opened
}

fn outbox(app: &WebApp) -> Vec<Value> {
    serde_json::from_str(&app.take_outbox()).expect("the outbox is a JSON array")
}

fn snapshots(items: &[Value]) -> Vec<&Value> {
    items
        .iter()
        .filter(|item| item["type"] == "snapshot")
        .map(|item| &item["snapshot"])
        .collect()
}

#[test]
fn a_prepared_library_opens_scans_and_reports_backfill() {
    let scanned = scanned();

    let items = outbox(&scanned.app);
    let snapshots = snapshots(&items);
    assert_eq!(snapshots.len(), 1, "{items:#?}");
    let snapshot = snapshots[0];
    assert_eq!(snapshot["screen"], serde_json::json!({ "type": "Library" }));
    let mut titles: Vec<&str> = snapshot["rows"]
        .as_array()
        .expect("rows")
        .iter()
        .map(|row| row["title"].as_str().expect("a title"))
        .collect();
    titles.sort_unstable();
    assert_eq!(titles, ["Ave Maria", "Kyrie"]);

    let backfill: Vec<Value> =
        serde_json::from_str(&scanned.app.backfill_needed_json()).expect("a JSON array");
    assert_eq!(backfill.len(), 2, "{backfill:#?}");
}

/// `notae pack` gives every file the same time, so only the entry says that the score changed.
#[test]
fn a_changed_score_of_the_same_size_and_time_gets_its_new_entry() {
    let opened = open();
    for (sha256, title) in [(SHA_AVE, "Old"), (SHA_KYRIE, "New")] {
        let file = serde_json::json!({
            "path": "Ave.pdf", "size": 3, "crc32": 1, "modified_millis": 315_532_800_000_i64, "sha256": sha256,
        });
        let manifest = serde_json::json!({ "version": 1, "dir": title, "files": [file] });
        let entry = serde_json::json!({
            "path": "Ave.pdf", "size": 3, "sha256": sha256, "number": null, "title": title,
            "composer": null, "text": title,
        });
        let sidecar = serde_json::json!({ "version": 1, "generator": "test", "scores": [entry] });
        opened
            .app
            .set_library(&manifest.to_string(), Some(sidecar.to_string().as_bytes()))
            .expect("a valid manifest");
        opened.app.library_root_picked("Samples".to_owned());
        pump_to_idle(&opened.app);

        let snapshot: Value = serde_json::from_str(&opened.app.snapshot_json()).expect("json");
        assert_eq!(snapshot["rows"][0]["title"], title);
        assert_eq!(snapshot["rows"][0]["note_key"], sha256);
    }
}

/// A score that moves to a hidden folder leaves the library as a deleted one does: what is kept by
/// its hash is there when it returns, and the details edited by hand are not.
#[test]
fn a_hidden_score_leaves_the_library_and_keeps_its_favorite_and_note() {
    let opened = open();
    let scan = |path: &str| -> Value {
        let file = |path: &str, sha256: &str| {
            serde_json::json!({
                "path": path, "size": 3, "crc32": 1, "modified_millis": 1_700_000_000_000_i64, "sha256": sha256,
            })
        };
        let files = [file(path, SHA_AVE), file("Kyrie.pdf", SHA_KYRIE)];
        let manifest = serde_json::json!({ "version": 1, "dir": "gen", "files": files });
        opened
            .app
            .set_library(&manifest.to_string(), None)
            .expect("a valid manifest");
        opened.app.library_root_picked("Samples".to_owned());
        pump_to_idle(&opened.app);
        serde_json::from_str(&opened.app.snapshot_json()).expect("json")
    };
    let ave = |snapshot: &Value| -> Option<Value> {
        let rows = snapshot["rows"].as_array().expect("rows");
        rows.iter().find(|row| row["note_key"] == SHA_AVE).cloned()
    };
    scan("Ave.pdf");
    for action in [
        serde_json::json!({ "type": "ToggleFavorite", "note_key": SHA_AVE }),
        serde_json::json!({ "type": "SaveScoreNote", "note_key": SHA_AVE, "text": "slowly" }),
        serde_json::json!({
            "type": "SaveMetadata", "note_key": SHA_AVE, "number": "", "title": "By hand", "composer": "", "tags": "",
        }),
    ] {
        opened.app.dispatch(&action.to_string()).expect("accepted");
        pump_to_idle(&opened.app);
    }
    let edited: Value = serde_json::from_str(&opened.app.snapshot_json()).expect("json");
    assert_eq!(ave(&edited).expect("listed")["title"], "By hand");

    assert_eq!(ave(&scan(".Trash-1000/files/Ave.pdf")), None);

    let back = ave(&scan("Ave.pdf")).expect("listed again");
    assert_eq!(back["favorite"], true);
    assert_eq!(back["score_note"], "slowly");
    assert_eq!(back["title"], "Ave");
}

#[test]
fn the_outbox_keeps_effects_in_order_and_only_the_newest_snapshot() {
    let opened = open();
    opened.app.take_outbox();

    for action in [
        r#"{"type":"OpenSearch"}"#,
        r#"{"type":"SearchChanged","query":"a"}"#,
        r#"{"type":"OpenPrivacyPolicy"}"#,
    ] {
        opened.app.dispatch(action).expect("a valid action");
    }

    let items = outbox(&opened.app);
    let snapshots = snapshots(&items);
    assert_eq!(snapshots.len(), 1, "{items:#?}");
    let current: Value = serde_json::from_str(&opened.app.snapshot_json()).expect("JSON");
    assert_eq!(snapshots[0]["revision"], current["revision"]);
    let effects: Vec<&Value> = items
        .iter()
        .filter(|item| item["type"] == "effect")
        .map(|item| &item["effect"])
        .collect();
    assert_eq!(effects.len(), 1, "{items:#?}");
    assert_eq!(effects[0]["type"], "OpenUrl");
    assert_eq!(opened.app.take_outbox(), "[]");
}

#[test]
fn data_names_outside_their_prefixes_are_refused() {
    let opened = open();
    let app = &opened.app;

    assert_eq!(app.read_data("favorites.json"), None);
    assert!(app.write_data("sets.json", b"x").is_err());
    assert!(app.write_data("web/library-manifest.json", b"x").is_err());
    assert!(app.write_data("web/../sets.json", b"x").is_err());
    app.write_data("web/link.json", b"{}").expect("a web name");
    assert_eq!(app.read_data("web/link.json"), Some(b"{}".to_vec()));
}

#[test]
fn a_bad_action_is_an_error_not_a_panic() {
    let opened = open();

    assert!(opened.app.dispatch("{").is_err());
    assert!(opened.app.dispatch(r#"{"type":"Nope"}"#).is_err());
    assert!(opened.app.pdf_opened(Some("{")).is_err());
    assert!(opened.app.store_page_texts("[1]").is_err());
}

#[test]
fn the_library_can_be_cleared_and_read_back() {
    let opened = open();
    assert_eq!(opened.app.library_manifest(), None);
    let manifest = r#"{"version":1,"dir":"g","files":[]}"#;

    opened.app.set_library(manifest, None).expect("valid");
    assert!(opened.app.library_manifest().is_some());
    opened.app.clear_library().expect("cleared");

    assert_eq!(opened.app.library_manifest(), None);
}

#[test]
fn snapshot_json_matches_the_golden_file() {
    let scanned = scanned();
    let mut snapshot: Value =
        serde_json::from_str(&scanned.app.snapshot_json()).expect("the snapshot is JSON");
    snapshot["revision"] = Value::from(0);
    let actual = format!(
        "{}\n",
        serde_json::to_string_pretty(&snapshot).expect("serializable")
    );

    let golden = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../../apps/notae-web/src/lib/core/golden-library.json");
    if std::env::var_os("NOTAE_UPDATE_GOLDEN").is_some_and(|value| value == "1") {
        std::fs::create_dir_all(golden.parent().expect("a parent")).expect("created");
        std::fs::write(&golden, &actual).expect("written");
    }
    let expected = std::fs::read_to_string(&golden)
        .expect("the golden file exists (NOTAE_UPDATE_GOLDEN=1 writes it)");
    assert_eq!(actual, expected);
}

fn effects(items: &[Value]) -> Vec<&Value> {
    items
        .iter()
        .filter(|item| item["type"] == "effect")
        .map(|item| &item["effect"])
        .collect()
}

fn dispatch(app: &WebApp, action: &Value) {
    app.dispatch(&action.to_string()).expect("a valid action");
    pump_to_idle(app);
}

/// The export the core hands over is read back as an import, which waits for the confirmation.
#[test]
fn an_export_is_written_and_read_back() {
    let scanned = scanned();
    let app = &scanned.app;
    dispatch(app, &serde_json::json!({ "type": "NewSet" }));
    dispatch(
        app,
        &serde_json::json!({ "type": "SaveSetDialog", "name": "Advent", "date": null, "notes": null }),
    );
    app.take_outbox();

    dispatch(app, &serde_json::json!({ "type": "ExportSets" }));
    let items = outbox(app);
    let export = effects(&items)
        .into_iter()
        .find(|effect| effect["type"] == "WriteExport")
        .cloned()
        .expect("a WriteExport effect");
    app.file_written(None);
    let snapshot: Value = serde_json::from_str(&app.snapshot_json()).expect("json");
    assert_eq!(snapshot["settings"]["export"]["type"], "Exported");

    app.import_file_read(export["json"].as_str().expect("the export").to_owned());
    let snapshot: Value = serde_json::from_str(&app.snapshot_json()).expect("json");
    assert_eq!(snapshot["import_confirmation"]["sets"], 1);
    assert_eq!(
        snapshot["import_confirmation"]["replaced"],
        serde_json::json!(["Advent"])
    );
}

#[test]
fn a_failed_export_or_import_is_shown_in_settings() {
    let opened = open();
    let app = &opened.app;

    app.file_written(Some("disk full".to_owned()));
    app.import_file_read("nonsense".to_owned());
    let snapshot: Value = serde_json::from_str(&app.snapshot_json()).expect("json");
    assert_eq!(
        snapshot["settings"]["export"],
        serde_json::json!({ "type": "Failed", "detail": "disk full" })
    );
    assert_eq!(snapshot["settings"]["import_status"]["type"], "Failed");
    assert_eq!(snapshot["import_confirmation"], Value::Null);

    app.import_file_failed("gone".to_owned());
    let snapshot: Value = serde_json::from_str(&app.snapshot_json()).expect("json");
    assert_eq!(
        snapshot["settings"]["import_status"]["error"],
        serde_json::json!({ "type": "Unreadable", "detail": "gone" })
    );
}

/// A manifest of `count` PDFs, numbered from `first`, each with its own content.
fn many(dir: &str, first: usize, count: usize) -> String {
    let files: Vec<Value> = (first..first + count)
        .map(|number| {
            serde_json::json!({
                "path": format!("{number:03} - Piece.pdf"), "size": 3, "crc32": number,
                "modified_millis": 1_700_000_000_000_i64, "sha256": format!("{number:064x}"),
            })
        })
        .collect();
    serde_json::json!({ "version": 1, "dir": dir, "files": files }).to_string()
}

/// The banner of the newest snapshot in the outbox, if it has one.
fn newest_banner(app: &WebApp) -> Option<Value> {
    snapshots(&outbox(app))
        .last()
        .map(|snapshot| snapshot["banner"].clone())
}

/// Pumps one at a time until a pump leaves the scan running past its listing.
fn pump_into_the_scan(app: &WebApp) {
    for _ in 0..10 {
        assert!(app.pump(), "the core went idle before the scan ran");
        if let Some(banner) = newest_banner(app)
            && banner["busy"] == true
            && banner["message"]["type"] != "ScanningLibrary"
        {
            return;
        }
    }
    panic!("no pump returned while the scan was running");
}

/// Under the pump driver the first scan takes more than one pump, so the Worker answers between
/// its parts.
#[test]
fn the_first_scan_runs_over_several_pumps() {
    let opened = open();
    opened
        .app
        .set_library(&many("gen", 0, 30), None)
        .expect("a valid manifest");
    opened.app.library_root_picked("Samples".to_owned());

    pump_into_the_scan(&opened.app);
    pump_to_idle(&opened.app);

    let snapshot: Value = serde_json::from_str(&opened.app.snapshot_json()).expect("json");
    assert_eq!(snapshot["banner"]["busy"], false);
    assert_eq!(snapshot["rows"].as_array().expect("rows").len(), 30);
}

/// A library replaced during a scan drops the scan: nothing of the old one is listed.
#[test]
fn a_library_replaced_during_the_scan_drops_it() {
    let opened = open();
    opened
        .app
        .set_library(&many("old", 0, 30), None)
        .expect("a valid manifest");
    opened.app.library_root_picked("Old".to_owned());
    pump_into_the_scan(&opened.app);

    opened
        .app
        .set_library(&many("new", 100, 2), None)
        .expect("a valid manifest");
    opened.app.library_root_picked("New".to_owned());
    pump_to_idle(&opened.app);

    let snapshot: Value = serde_json::from_str(&opened.app.snapshot_json()).expect("json");
    assert_eq!(snapshot["banner"]["busy"], false);
    let mut keys: Vec<&str> = snapshot["rows"]
        .as_array()
        .expect("rows")
        .iter()
        .map(|row| row["note_key"].as_str().expect("a key"))
        .collect();
    keys.sort_unstable();
    assert_eq!(keys, [format!("{:064x}", 100), format!("{:064x}", 101)]);
}
