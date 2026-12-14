//! The sync engine, driven with hand-written server answers (no server).

use std::sync::Arc;

use notae_app_core::data_files::{DataFiles, FsDataFiles};
use notae_app_core::favorites::{Favorites, PieceRef};
use notae_app_core::overlays::{Overlay, OverlayStore, PageOverlay, Stroke, Tool};
use notae_app_core::recent::RecentScores;
use notae_app_core::score_notes::ScoreNotes;
use notae_app_core::sets::{ItemKind, Set, SetItem, SetStore};
use notae_app_core::sync::{
    HttpRequest, HttpResponse, SyncEngine, SyncError, SyncKinds, SyncOutcome, SyncPhase, SyncState,
    SyncStores, SyncTrigger, Tombstone,
};
use notae_app_core::ui_prefs::UiPrefs;
use notae_sync::wire::{PushRequest, PushResult};
use notae_sync::{ChainKeys, Envelope, Kind, SyncCode, hex};
use serde_json::json;

const SERVER: &str = "https://sync.example.com";
const SEED: [u8; 32] = [7; 32];

fn key(c: char) -> String {
    c.to_string().repeat(64)
}

fn piece(c: char) -> PieceRef {
    PieceRef {
        key: key(c),
        path: format!("{c}.pdf"),
    }
}

fn no_settings() -> SyncKinds {
    SyncKinds {
        everything: false,
        settings: false,
        ..SyncKinds::default()
    }
}

fn keys() -> ChainKeys {
    ChainKeys::derive(&SyncCode::from_seed(SEED))
}

fn records_url() -> String {
    format!("{SERVER}/v1/chains/{}/records", keys().chain_id())
}

fn pull_url(since: u64) -> String {
    format!("{}?since={since}&limit=500", records_url())
}

/// The stores of one device, on a temporary folder.
struct Device {
    _dir: tempfile::TempDir,
    files: Arc<dyn DataFiles>,
    favorites: Favorites,
    sets: SetStore,
    notes: ScoreNotes,
    overlays: OverlayStore,
    recent: RecentScores,
    prefs: UiPrefs,
}

impl Device {
    fn new() -> Self {
        let dir = tempfile::tempdir().expect("temporary directory");
        let files: Arc<dyn DataFiles> =
            Arc::new(FsDataFiles::new(dir.path().to_path_buf()).expect("data files"));
        Self {
            _dir: dir,
            overlays: OverlayStore::new(Arc::clone(&files)),
            files,
            favorites: Favorites::default(),
            sets: SetStore::default(),
            notes: ScoreNotes::default(),
            recent: RecentScores::default(),
            prefs: UiPrefs::default(),
        }
    }

    fn stores(&mut self) -> SyncStores<'_> {
        SyncStores {
            favorites: &mut self.favorites,
            sets: &mut self.sets,
            notes: &mut self.notes,
            overlays: &self.overlays,
            recent: &mut self.recent,
            prefs: &mut self.prefs,
        }
    }

    /// An engine resumed on the test chain. The settings do not sync, so a round pushes only
    /// what a test sets up.
    fn engine(&self) -> SyncEngine {
        let mut engine = SyncEngine::load(Arc::clone(&self.files));
        engine.resume(SERVER, &hex::encode(&SEED)).expect("resume");
        engine.set_kinds(no_settings());
        engine
    }

    fn next(&mut self, engine: &mut SyncEngine) -> Option<HttpRequest> {
        engine.next_request(&self.stores())
    }

    fn answer(
        &mut self,
        engine: &mut SyncEngine,
        status: u16,
        body: &str,
        now_ms: i64,
    ) -> Vec<SyncOutcome> {
        engine.handle_response(
            HttpResponse {
                status,
                body: body.to_owned(),
            },
            &mut self.stores(),
            now_ms,
        )
    }

    fn state(&self) -> Option<SyncState> {
        SyncState::load(self.files.as_ref())
    }

    /// Everything the stores hold, to compare before and after.
    fn snapshot(&mut self) -> String {
        format!("{:?}", self.stores().local_records(&SyncKinds::default()))
    }
}

fn sealed(keys: &ChainKeys, envelope: &Envelope) -> (String, String) {
    let (id, blob) = keys.seal_envelope(envelope).expect("seal");
    (id, hex::encode(&blob))
}

/// A pull page with these envelopes at these versions.
fn page(records: &[(&Envelope, u64)], cursor: u64, more: bool) -> String {
    let keys = keys();
    let records: Vec<_> = records
        .iter()
        .map(|(envelope, version)| {
            let (id, blob) = sealed(&keys, envelope);
            json!({"id": id, "version": version, "blob": blob})
        })
        .collect();
    json!({"records": records, "cursor": cursor, "more": more}).to_string()
}

fn empty_page(cursor: u64) -> String {
    page(&[], cursor, false)
}

fn push_body(request: &HttpRequest) -> PushRequest {
    assert_eq!(request.method, "POST");
    serde_json::from_str(request.body.as_deref().expect("a body")).expect("a push")
}

/// The envelopes of a push, opened.
fn pushed(request: &HttpRequest) -> Vec<(Envelope, u64)> {
    let keys = keys();
    push_body(request)
        .records
        .into_iter()
        .map(|record| {
            let blob = hex::decode(&record.blob).expect("hex");
            (
                keys.open_envelope(&record.id, &blob).expect("opens"),
                record.base,
            )
        })
        .collect()
}

/// `ok` for every write of `request`, at versions from `first`.
fn all_ok(request: &HttpRequest, first: u64) -> String {
    let results: Vec<_> = push_body(request)
        .records
        .into_iter()
        .zip(first..)
        .map(|(record, version)| PushResult::Ok {
            id: record.id,
            version,
        })
        .collect();
    json!({ "results": results }).to_string()
}

fn note(c: char, text: &str, modified: i64) -> Envelope {
    Envelope::new(
        Kind::ScoreNote,
        &key(c),
        modified,
        json!({"key": key(c), "path": format!("{c}.pdf"), "text": text, "modified": modified}),
    )
}

fn favorite(c: char, starred: i64) -> Envelope {
    Envelope::new(
        Kind::Favorite,
        &key(c),
        starred,
        serde_json::to_value(piece(c)).expect("json"),
    )
}

/// Runs a round where the server has nothing new and takes every push; returns the requests.
fn quiet_round(device: &mut Device, engine: &mut SyncEngine, cursor: u64) -> Vec<HttpRequest> {
    let mut requests = Vec::new();
    let mut version = cursor + 1;
    while let Some(request) = device.next(engine) {
        let body = if request.method == "GET" {
            empty_page(cursor)
        } else {
            let body = all_ok(&request, version);
            version += 100;
            body
        };
        requests.push(request);
        device.answer(engine, 200, &body, 1);
    }
    requests
}

#[test]
fn off_makes_no_request() {
    let mut device = Device::new();
    let mut engine = SyncEngine::load(Arc::clone(&device.files));
    assert!(!engine.start_round(SyncTrigger::Manual, 0));
    assert_eq!(device.next(&mut engine), None);
    assert_eq!(engine.info().phase, SyncPhase::Off);
    assert_eq!(engine.words(), None);
    assert_eq!(engine.qr(), None);
}

#[test]
fn create_pushes_settings_first_then_pulls() {
    let mut device = Device::new();
    let mut engine = SyncEngine::load(Arc::clone(&device.files));
    device.notes.set(piece('a'), "mine", 5);
    engine.create(SERVER).expect("create");
    assert_eq!(engine.info().phase, SyncPhase::Creating);
    let words = engine.words().expect("words");
    let keys = ChainKeys::derive(&SyncCode::parse(&words).expect("a code"));
    let url = format!("{SERVER}/v1/chains/{}/records", keys.chain_id());

    let first = device.next(&mut engine).expect("a request");
    assert_eq!(first.method, "POST");
    assert_eq!(first.url, url);
    assert_eq!(first.bearer, keys.auth_token());
    let body = push_body(&first);
    assert_eq!(body.records.len(), 1);
    assert_eq!(body.records[0].id, keys.record_id("settings", "settings"));
    assert_eq!(body.records[0].base, 0);
    device.answer(&mut engine, 200, &all_ok(&first, 1), 10);

    let pull = device.next(&mut engine).expect("a pull");
    assert_eq!(pull.method, "GET");
    assert_eq!(pull.url, format!("{url}?since=0&limit=500"));
    let mut outcomes = device.answer(&mut engine, 200, &empty_page(1), 10);
    // Then the local note goes up.
    let push = device.next(&mut engine).expect("a push");
    assert_eq!(push_body(&push).records.len(), 1);
    outcomes.extend(device.answer(&mut engine, 200, &all_ok(&push, 2), 11));
    assert_eq!(device.next(&mut engine), None);

    let seed_hex = hex::encode(SyncCode::parse(&words).expect("code").seed());
    assert!(outcomes.contains(&SyncOutcome::StoreSecret {
        server: SERVER.to_owned(),
        seed_hex,
    }));
    let info = engine.info();
    assert_eq!(info.phase, SyncPhase::On);
    assert!(!info.running);
    assert_eq!(info.last_success_ms, Some(11));
    assert_eq!(info.last_error, None);
    assert_eq!(info.server.as_deref(), Some(SERVER));
}

#[test]
fn join_404_goes_back_off_without_secret() {
    let mut device = Device::new();
    device.notes.set(piece('a'), "mine", 5);
    let before = device.snapshot();
    let mut engine = SyncEngine::load(Arc::clone(&device.files));
    engine
        .join(SERVER, &SyncCode::from_seed(SEED).words())
        .expect("join");
    assert_eq!(engine.info().phase, SyncPhase::Joining);
    let request = device.next(&mut engine).expect("a pull");
    assert_eq!(request.method, "GET");
    assert_eq!(request.url, pull_url(0));
    let outcomes = device.answer(&mut engine, 404, r#"{"error":"not_found"}"#, 1);
    assert!(outcomes.is_empty(), "{outcomes:?}");
    let info = engine.info();
    assert_eq!(info.phase, SyncPhase::Off);
    assert_eq!(info.last_error, Some(SyncError::NoChain));
    assert!(!info.running);
    assert_eq!(device.next(&mut engine), None);
    assert_eq!(device.snapshot(), before);
    assert_eq!(device.state(), None);
}

#[test]
fn join_against_html_server_changes_nothing() {
    let mut device = Device::new();
    device.favorites.put(piece('a'), 3);
    let before = device.snapshot();
    let mut engine = SyncEngine::load(Arc::clone(&device.files));
    engine
        .join(SERVER, &SyncCode::from_seed(SEED).words())
        .expect("join");
    device.next(&mut engine).expect("a pull");
    let outcomes = device.answer(&mut engine, 200, "<html><body>Wi-Fi login</body></html>", 1);
    assert!(outcomes.is_empty());
    assert_eq!(engine.info().phase, SyncPhase::Off);
    assert_eq!(engine.info().last_error, Some(SyncError::BadResponse));
    assert_eq!(device.snapshot(), before);
    assert_eq!(device.state(), None);
}

#[test]
fn bad_words_and_address_fail_before_any_request() {
    let mut device = Device::new();
    let mut engine = SyncEngine::load(Arc::clone(&device.files));
    let words = SyncCode::from_seed(SEED).words();
    assert_eq!(
        engine.join("http://sync.example.com", &words),
        Err(SyncError::BadAddress)
    );
    assert_eq!(engine.create("ftp://x"), Err(SyncError::BadAddress));
    assert!(matches!(
        engine.join(SERVER, "abandon abandon"),
        Err(SyncError::BadCode { .. })
    ));
    assert!(matches!(
        engine.resume(SERVER, "zz"),
        Err(SyncError::BadCode { .. })
    ));
    assert_eq!(
        engine.resume("nope", &hex::encode(&SEED)),
        Err(SyncError::BadAddress)
    );
    assert_eq!(engine.info().phase, SyncPhase::Off);
    assert_eq!(device.next(&mut engine), None);
}

#[test]
fn gone_turns_off_and_forgets() {
    let mut device = Device::new();
    device.notes.set(piece('a'), "mine", 5);
    let mut engine = device.engine();
    assert!(engine.start_round(SyncTrigger::Manual, 0));
    device.next(&mut engine).expect("a pull");
    device.answer(&mut engine, 200, &empty_page(0), 1);
    device.next(&mut engine).expect("a push");
    assert!(device.state().is_some());
    let before = device.snapshot();
    let outcomes = device.answer(&mut engine, 410, r#"{"error":"deleted"}"#, 2);
    assert_eq!(outcomes, vec![SyncOutcome::ForgetSecret]);
    let info = engine.info();
    assert_eq!(info.phase, SyncPhase::Off);
    assert_eq!(info.last_error, Some(SyncError::Deleted));
    assert!(!info.running);
    assert_eq!(device.state(), None);
    assert_eq!(device.snapshot(), before);
    assert_eq!(engine.words(), None);
    assert!(!engine.start_round(SyncTrigger::Manual, 3));
}

#[test]
fn conflict_with_blob_merges_and_retries_with_new_base() {
    let mut device = Device::new();
    device.notes.set(piece('a'), "mine", 2_000);
    device.notes.set(piece('b'), "mine too", 2_000);
    let mut engine = device.engine();
    assert!(engine.start_round(SyncTrigger::Manual, 0));
    device.next(&mut engine).expect("a pull");
    device.answer(&mut engine, 200, &empty_page(0), 1);
    let push = device.next(&mut engine).expect("a push");
    let writes = push_body(&push).records;
    assert_eq!(writes.len(), 2);
    let keys = keys();
    let id_a = keys.record_id("score_note", &key('a'));
    let id_b = keys.record_id("score_note", &key('b'));
    // The server holds an older copy of a (local wins) and a newer copy of b (server wins).
    let (_, older) = sealed(&keys, &note('a', "older", 1_000));
    let (_, newer) = sealed(&keys, &note('b', "newer", 3_000));
    let results = json!({"results": writes.iter().map(|w| {
        if w.id == id_a {
            json!({"status": "conflict", "id": id_a, "version": 7, "blob": older})
        } else {
            json!({"status": "conflict", "id": id_b, "version": 8, "blob": newer})
        }
    }).collect::<Vec<_>>()});
    let outcomes = device.answer(&mut engine, 200, &results.to_string(), 2);
    assert!(outcomes.contains(&SyncOutcome::Saved(notae_app_core::sync::Changed::NOTES)));
    assert_eq!(device.notes.get(&key('b')), Some("newer"));

    let retry = device.next(&mut engine).expect("a retry");
    let again = pushed(&retry);
    assert_eq!(again.len(), 1, "only a is pushed again");
    assert_eq!(again[0].0.key, key('a'));
    assert_eq!(again[0].1, 7, "with the server's version as base");
    device.answer(&mut engine, 200, &all_ok(&retry, 9), 3);
    assert_eq!(device.next(&mut engine), None);
    assert_eq!(engine.info().last_error, None);
    let state = device.state().expect("state");
    assert_eq!(state.records[&id_a].base, 9);
    assert_eq!(state.records[&id_b].base, 8);
}

#[test]
fn conflict_retries_are_bounded() {
    let mut device = Device::new();
    device.notes.set(piece('a'), "mine", 2_000);
    let mut engine = device.engine();
    assert!(engine.start_round(SyncTrigger::Manual, 0));
    device.next(&mut engine).expect("a pull");
    device.answer(&mut engine, 200, &empty_page(0), 1);
    let keys = keys();
    let id = keys.record_id("score_note", &key('a'));
    let mut pushes = 0;
    while let Some(request) = device.next(&mut engine) {
        assert_eq!(request.method, "POST");
        pushes += 1;
        assert!(pushes <= 4, "never more than 3 retries");
        let (_, older) = sealed(&keys, &note('a', "older", 1_000));
        let body = json!({"results": [{"status": "conflict", "id": id, "version": 10 + pushes, "blob": older}]});
        device.answer(&mut engine, 200, &body.to_string(), 2);
    }
    assert_eq!(pushes, 4);
    assert!(!engine.info().running);
    assert_eq!(device.notes.get(&key('a')), Some("mine"));
}

#[test]
fn conflict_without_blob_pulls_again() {
    let mut device = Device::new();
    device.notes.set(piece('a'), "mine", 2_000);
    let mut engine = device.engine();
    assert!(engine.start_round(SyncTrigger::Manual, 0));
    device.next(&mut engine).expect("a pull");
    device.answer(&mut engine, 200, &empty_page(4), 1);
    device.next(&mut engine).expect("a push");
    let id = keys().record_id("score_note", &key('a'));
    let body = json!({"results": [{"status": "conflict", "id": id, "version": 6}]});
    device.answer(&mut engine, 200, &body.to_string(), 2);
    let pull = device.next(&mut engine).expect("a pull again");
    assert_eq!(pull.url, pull_url(4));
    let older = note('a', "older", 1_000);
    device.answer(&mut engine, 200, &page(&[(&older, 6)], 6, false), 3);
    let push = device.next(&mut engine).expect("the push again");
    assert_eq!(pushed(&push)[0].1, 6);
    device.answer(&mut engine, 200, &all_ok(&push, 7), 4);
    assert_eq!(device.next(&mut engine), None);
    assert_eq!(device.notes.get(&key('a')), Some("mine"));
}

#[test]
fn pages_until_more_false_and_cursor_saved_per_page() {
    let mut device = Device::new();
    let mut engine = device.engine();
    assert!(engine.start_round(SyncTrigger::Manual, 0));
    let first = device.next(&mut engine).expect("a pull");
    assert_eq!(first.method, "GET");
    assert_eq!(first.url, pull_url(0));
    assert_eq!(first.bearer, keys().auth_token());
    assert_eq!(first.body, None);
    let outcomes = device.answer(
        &mut engine,
        200,
        &page(
            &[(&favorite('a', 10), 1), (&note('a', "one", 10), 2)],
            2,
            true,
        ),
        1,
    );
    assert!(outcomes.iter().any(|o| matches!(o, SyncOutcome::Saved(_))));
    assert_eq!(device.state().expect("state").cursor, 2);
    assert!(device.favorites.contains(&key('a')));

    let second = device.next(&mut engine).expect("the next page");
    assert_eq!(second.url, pull_url(2));
    device.answer(
        &mut engine,
        200,
        &page(&[(&favorite('b', 11), 3)], 3, false),
        2,
    );
    assert_eq!(device.state().expect("state").cursor, 3);
    // Nothing local is new, so the round ends here.
    assert_eq!(device.next(&mut engine), None);
    assert_eq!(engine.info().last_success_ms, Some(2));
    assert_eq!(device.favorites.items().len(), 2);
}

#[test]
fn interrupted_round_resumes_without_loss() {
    let mut device = Device::new();
    let mut engine = device.engine();
    // A first round pushes the note.
    device.notes.set(piece('a'), "v1", 1_000);
    assert!(engine.start_round(SyncTrigger::Manual, 0));
    quiet_round(&mut device, &mut engine, 0);
    let id = keys().record_id("score_note", &key('a'));
    let base = device.state().expect("state").records[&id].base;
    // Edit, then a round where a page arrives and the push never gets an answer.
    device.notes.set(piece('a'), "v2", 2_000);
    assert!(engine.start_round(SyncTrigger::Manual, 10));
    device.next(&mut engine).expect("a pull");
    device.answer(
        &mut engine,
        200,
        &page(&[(&favorite('b', 5), 200)], 200, false),
        11,
    );
    let push = device.next(&mut engine).expect("a push");
    assert_eq!(pushed(&push)[0].1, base);
    engine.transport_failed("connection reset".to_owned());
    assert_eq!(
        engine.info().last_error,
        Some(SyncError::Offline {
            detail: "connection reset".to_owned()
        })
    );
    assert!(!engine.info().running);
    assert_eq!(engine.info().phase, SyncPhase::On);

    // A new engine (the app restarted) resumes: the edit is pushed again with the stored base.
    let mut engine = device.engine();
    assert!(engine.start_round(SyncTrigger::Manual, 20));
    let pull = device.next(&mut engine).expect("a pull");
    assert_eq!(pull.url, pull_url(200));
    device.answer(&mut engine, 200, &empty_page(200), 21);
    let push = device.next(&mut engine).expect("the push again");
    let again = pushed(&push);
    assert_eq!(again.len(), 1);
    assert_eq!(again[0].0.data.as_ref().expect("data")["text"], "v2");
    assert_eq!(again[0].1, base);
    device.answer(&mut engine, 200, &all_ok(&push, 201), 22);
    assert_eq!(device.next(&mut engine), None);
    assert!(
        device.favorites.contains(&key('b')),
        "the pulled item stays"
    );
}

#[test]
fn foreground_is_throttled_to_three_minutes() {
    let mut device = Device::new();
    let mut engine = device.engine();
    assert!(engine.start_round(SyncTrigger::Foreground, 0));
    assert!(!engine.start_round(SyncTrigger::Manual, 0), "a round runs");
    engine.transport_failed("offline".to_owned());
    assert!(!engine.start_round(SyncTrigger::Foreground, 179_999));
    assert!(engine.start_round(SyncTrigger::Foreground, 180_000));
    engine.transport_failed("offline".to_owned());
    assert!(engine.start_round(SyncTrigger::Manual, 180_001));
    engine.transport_failed("offline".to_owned());
    assert!(engine.start_round(SyncTrigger::LocalChange, 180_002));
    engine.transport_failed("offline".to_owned());
    assert!(engine.start_round(SyncTrigger::Manual, 180_003));
    let _ = device.next(&mut engine);
}

fn big_drawing() -> Overlay {
    // About 1.2 MiB of JSON: well past the 1 MiB a sealed record may have.
    let points: Vec<f32> = (0..150_000u32).map(|n| n as f32 / 7.0).collect();
    Overlay {
        content_key: key('a'),
        pages: vec![PageOverlay {
            page: 0,
            strokes: vec![Stroke {
                tool: Tool::Pen,
                color: 0xFF00_0000,
                width: 0.003,
                points,
            }],
            texts: Vec::new(),
        }],
        modified: 50,
    }
}

fn a_set() -> Set {
    Set {
        id: "s1".to_owned(),
        name: "Advent".to_owned(),
        date: None,
        notes: None,
        modified: 1,
        modified_ms: 40,
        items: vec![SetItem {
            id: "i1".to_owned(),
            kind: ItemKind::Piece(piece('a')),
            set_note: None,
            number: None,
            title: None,
        }],
        last_opened_item: None,
    }
}

#[test]
fn oversized_drawing_is_skipped_and_reported() {
    let mut device = Device::new();
    device.sets.put(a_set());
    device
        .overlays
        .put("s1", "i1", &big_drawing())
        .expect("drawing");
    device.notes.set(piece('a'), "note", 5);
    let mut engine = device.engine();
    assert!(engine.start_round(SyncTrigger::Manual, 0));
    let requests = quiet_round(&mut device, &mut engine, 0);
    let kinds: Vec<Kind> = requests
        .iter()
        .filter(|r| r.method == "POST")
        .flat_map(|r| pushed(r).into_iter().map(|(e, _)| e.kind))
        .collect();
    assert!(!kinds.contains(&Kind::Drawing), "{kinds:?}");
    assert!(kinds.contains(&Kind::Set));
    assert!(kinds.contains(&Kind::ScoreNote));
    let info = engine.info();
    assert!(!info.running);
    assert_eq!(info.last_error, Some(SyncError::TooLarge { records: 1 }));
    assert!(info.last_success_ms.is_some());
}

#[test]
fn kind_turned_back_on_repulls_from_zero() {
    let mut device = Device::new();
    let mut engine = device.engine();
    assert!(engine.start_round(SyncTrigger::Manual, 0));
    device.next(&mut engine).expect("a pull");
    // Notes are on: the page moves the cursor to 5.
    device.answer(&mut engine, 200, &empty_page(5), 1);
    assert_eq!(device.next(&mut engine), None);

    let off = SyncKinds {
        score_notes: false,
        ..no_settings()
    };
    engine.set_kinds(off);
    assert_eq!(engine.info().kinds, off);
    // While notes are off, a pulled note is not applied and a local one not pushed.
    device.notes.set(piece('b'), "local", 5);
    assert!(engine.start_round(SyncTrigger::Manual, 2));
    let pull = device.next(&mut engine).expect("a pull");
    assert_eq!(pull.url, pull_url(5));
    device.answer(
        &mut engine,
        200,
        &page(&[(&note('a', "theirs", 9), 6)], 6, false),
        3,
    );
    assert_eq!(device.notes.get(&key('a')), None);
    assert_eq!(device.next(&mut engine), None, "nothing to push");

    engine.set_kinds(no_settings());
    assert!(device.state().expect("state").repull);
    assert!(engine.start_round(SyncTrigger::Manual, 4));
    let pull = device.next(&mut engine).expect("a pull");
    assert_eq!(pull.url, pull_url(0));
    device.answer(
        &mut engine,
        200,
        &page(&[(&note('a', "theirs", 9), 6)], 6, false),
        5,
    );
    assert_eq!(device.notes.get(&key('a')), Some("theirs"));
    assert!(!device.state().expect("state").repull);
    let push = device.next(&mut engine).expect("the local note");
    assert_eq!(pushed(&push)[0].0.key, key('b'));
    device.answer(&mut engine, 200, &all_ok(&push, 7), 6);
    assert!(engine.start_round(SyncTrigger::Manual, 7));
    assert_eq!(device.next(&mut engine).expect("a pull").url, pull_url(6));
}

#[test]
fn tombstones_push_once_then_clear() {
    let mut device = Device::new();
    let mut engine = device.engine();
    engine.record_deletion(Kind::Favorite, &key('a'), 77);
    assert_eq!(device.state().expect("state").tombstones.len(), 1);
    assert!(engine.start_round(SyncTrigger::Manual, 0));
    let requests = quiet_round(&mut device, &mut engine, 0);
    let posts: Vec<_> = requests.iter().filter(|r| r.method == "POST").collect();
    assert_eq!(posts.len(), 1);
    let sent = pushed(posts[0]);
    assert_eq!(sent.len(), 1);
    assert_eq!(
        sent[0].0,
        Envelope::tombstone(Kind::Favorite, &key('a'), 77)
    );
    assert!(device.state().expect("state").tombstones.is_empty());

    assert!(engine.start_round(SyncTrigger::Manual, 1));
    let requests = quiet_round(&mut device, &mut engine, 0);
    assert!(requests.iter().all(|r| r.method == "GET"), "pushed once");
}

#[test]
fn deletions_are_not_recorded_while_off() {
    let device = Device::new();
    let mut engine = SyncEngine::load(Arc::clone(&device.files));
    engine.record_deletion(Kind::Favorite, &key('a'), 1);
    assert_eq!(device.state(), None);
}

#[test]
fn redirect_status_is_an_error() {
    let mut device = Device::new();
    let mut engine = device.engine();
    assert!(engine.start_round(SyncTrigger::Manual, 0));
    device.next(&mut engine).expect("a pull");
    device.answer(&mut engine, 302, "", 1);
    let info = engine.info();
    assert_eq!(info.last_error, Some(SyncError::Server { status: 302 }));
    assert_eq!(info.phase, SyncPhase::On);
    assert!(!info.running);
    assert_eq!(device.next(&mut engine), None);
}

#[test]
fn unauthorized_and_not_found_while_on_are_errors_to_retry() {
    let mut device = Device::new();
    let mut engine = device.engine();
    for (status, error) in [(401, SyncError::Unauthorized), (404, SyncError::NoChain)] {
        assert!(engine.start_round(SyncTrigger::Manual, 0));
        device.next(&mut engine).expect("a pull");
        let outcomes = device.answer(&mut engine, status, r#"{"error":"x"}"#, 1);
        assert!(outcomes.is_empty());
        let info = engine.info();
        assert_eq!(info.last_error, Some(error));
        assert_eq!(info.phase, SyncPhase::On);
        assert!(device.state().is_some(), "nothing is forgotten");
    }
}

#[test]
fn a_newer_local_deletion_survives_an_older_pulled_record() {
    let mut device = Device::new();
    let mut engine = device.engine();
    engine.record_deletion(Kind::Favorite, &key('a'), 500);
    engine.record_deletion(Kind::Favorite, &key('b'), 500);
    assert!(engine.start_round(SyncTrigger::Manual, 0));
    device.next(&mut engine).expect("a pull");
    // a was starred before the deletion; b at the same ms (the server wins a tie).
    device.answer(
        &mut engine,
        200,
        &page(
            &[(&favorite('a', 400), 3), (&favorite('b', 500), 4)],
            4,
            false,
        ),
        1,
    );
    assert!(!device.favorites.contains(&key('a')));
    assert!(device.favorites.contains(&key('b')));
    let tombstones = device.state().expect("state").tombstones;
    assert_eq!(
        tombstones,
        vec![Tombstone {
            kind: Kind::Favorite,
            key: key('a'),
            modified: 500
        }]
    );
    let push = device.next(&mut engine).expect("the deletion");
    let sent = pushed(&push);
    assert_eq!(sent.len(), 1);
    assert!(sent[0].0.deleted);
    assert_eq!(sent[0].0.key, key('a'));
    assert_eq!(sent[0].1, 3, "against the pulled version");
}

#[test]
fn an_applied_record_is_not_pushed_back_after_normalising() {
    let mut device = Device::new();
    let mut engine = device.engine();
    assert!(engine.start_round(SyncTrigger::Manual, 0));
    device.next(&mut engine).expect("a pull");
    // The store trims the text, so its data differs from the envelope's.
    device.answer(
        &mut engine,
        200,
        &page(&[(&note('a', "  spaced  ", 9), 1)], 1, false),
        1,
    );
    assert_eq!(device.notes.get(&key('a')), Some("spaced"));
    assert_eq!(device.next(&mut engine), None, "nothing to push");
}

#[test]
fn a_record_that_does_not_open_is_skipped() {
    let mut device = Device::new();
    let mut engine = device.engine();
    assert!(engine.start_round(SyncTrigger::Manual, 0));
    device.next(&mut engine).expect("a pull");
    let keys = keys();
    let good = favorite('a', 10);
    let (good_id, good_blob) = sealed(&keys, &good);
    // b's envelope sealed under c's id: a peer moving a record under another key.
    let moved = favorite('b', 10);
    let c_id = keys.record_id("favorite", &key('c'));
    let moved_blob = hex::encode(
        &keys
            .seal(&c_id, &serde_json::to_vec(&moved).expect("json"))
            .expect("seal"),
    );
    let body = json!({"records": [
        {"id": keys.record_id("favorite", &key('d')), "version": 1, "blob": "00ff"},
        {"id": c_id, "version": 2, "blob": moved_blob},
        {"id": good_id, "version": 3, "blob": good_blob},
    ], "cursor": 3, "more": false});
    device.answer(&mut engine, 200, &body.to_string(), 1);
    assert_eq!(device.favorites.items().len(), 1);
    assert!(device.favorites.contains(&key('a')));
    assert_eq!(device.state().expect("state").cursor, 3);
    assert_eq!(device.next(&mut engine), None);
    let info = engine.info();
    assert!(!info.running);
    assert_eq!(info.last_error, Some(SyncError::BadResponse));
}

#[test]
fn trimmed_recent_scores_become_tombstones() {
    let mut device = Device::new();
    for n in 0..30u32 {
        let c = char::from_digit(n % 10, 10).expect("digit");
        let k = format!("{:0>64}", format!("{c}{n}"));
        device.recent.put(&k, "x.pdf", 1_000 + i64::from(n));
    }
    let oldest = device.recent.keys().last().expect("an oldest").clone();
    let mut engine = device.engine();
    assert!(engine.start_round(SyncTrigger::Manual, 0));
    device.next(&mut engine).expect("a pull");
    let newer = Envelope::new(
        Kind::Recent,
        &key('f'),
        5_000,
        json!({"key": key('f'), "path": "f.pdf", "opened": 5_000}),
    );
    device.answer(&mut engine, 200, &page(&[(&newer, 1)], 1, false), 7);
    assert!(device.recent.keys().contains(&key('f')));
    assert!(!device.recent.keys().contains(&oldest));
    let state = device.state().expect("state");
    assert!(state.tombstones.contains(&Tombstone {
        kind: Kind::Recent,
        key: oldest,
        modified: 7,
    }));
}

#[test]
fn delete_chain_sends_delete_then_turns_off() {
    let mut device = Device::new();
    let mut engine = device.engine();
    assert!(engine.delete_chain());
    assert_eq!(engine.info().phase, SyncPhase::Deleting);
    let request = device.next(&mut engine).expect("a delete");
    assert_eq!(request.method, "DELETE");
    assert_eq!(
        request.url,
        format!("{SERVER}/v1/chains/{}", keys().chain_id())
    );
    let outcomes = device.answer(&mut engine, 204, "", 1);
    assert_eq!(outcomes, vec![SyncOutcome::ForgetSecret]);
    assert_eq!(engine.info().phase, SyncPhase::Off);
    assert_eq!(device.state(), None);
    assert!(!engine.delete_chain());
}

#[test]
fn delete_chain_that_fails_stays_on() {
    let mut device = Device::new();
    let mut engine = device.engine();
    assert!(engine.delete_chain());
    device.next(&mut engine).expect("a delete");
    device.answer(&mut engine, 500, r#"{"error":"internal"}"#, 1);
    assert_eq!(engine.info().phase, SyncPhase::On);
    assert_eq!(
        engine.info().last_error,
        Some(SyncError::Server { status: 500 })
    );
}

#[test]
fn leave_forgets_and_keeps_data() {
    let mut device = Device::new();
    device.notes.set(piece('a'), "mine", 1);
    let mut engine = device.engine();
    engine.record_deletion(Kind::Favorite, &key('b'), 1);
    assert!(engine.words().is_some());
    assert!(engine.qr().is_some());
    assert_eq!(engine.leave(), vec![SyncOutcome::ForgetSecret]);
    assert_eq!(engine.info().phase, SyncPhase::Off);
    assert_eq!(device.state(), None);
    assert_eq!(device.notes.get(&key('a')), Some("mine"));
    assert_eq!(engine.words(), None);
}
