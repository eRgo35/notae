//! The server's routing, authentication, compare-and-set and limits, on an in-memory store.

use notae_sync::hex;
use notae_sync::wire::{PullResponse, PushResponse, PushResult};
use notae_sync_server::{Limits, Request, Response, Store, handle};
use serde_json::{Value, json};

const CHAIN: &str = "1111111111111111111111111111111111111111111111111111111111111111";
const TOKEN: &str = "2222222222222222222222222222222222222222222222222222222222222222";
const OTHER: &str = "3333333333333333333333333333333333333333333333333333333333333333";

fn id(n: u8) -> String {
    hex::encode(&[n; 32])
}

fn request(method: &str, url: &str, token: Option<&str>, body: &[u8]) -> Request {
    Request {
        method: method.into(),
        url: url.into(),
        authorization: token.map(|t| format!("Bearer {t}")),
        body: body.to_vec(),
    }
}

fn records_url(chain: &str) -> String {
    format!("/v1/chains/{chain}/records")
}

fn push(store: &mut Store, token: &str, records: Value) -> Response {
    let body = serde_json::to_vec(&json!({ "records": records })).unwrap();
    handle(
        store,
        &request("POST", &records_url(CHAIN), Some(token), &body),
    )
}

fn pull(store: &mut Store, query: &str) -> PullResponse {
    let response = handle(
        store,
        &request(
            "GET",
            &format!("{}{query}", records_url(CHAIN)),
            Some(TOKEN),
            b"",
        ),
    );
    assert_eq!(
        response.status,
        200,
        "{}",
        String::from_utf8_lossy(&response.body)
    );
    serde_json::from_slice(&response.body).unwrap()
}

fn results(response: &Response) -> Vec<PushResult> {
    assert_eq!(
        response.status,
        200,
        "{}",
        String::from_utf8_lossy(&response.body)
    );
    serde_json::from_slice::<PushResponse>(&response.body)
        .unwrap()
        .results
}

fn error(response: &Response) -> (u16, String) {
    let body: Value = serde_json::from_slice(&response.body).unwrap();
    (response.status, body["error"].as_str().unwrap().to_owned())
}

fn store() -> Store {
    Store::in_memory().unwrap()
}

#[test]
fn health() {
    let response = handle(&mut store(), &request("GET", "/v1/health", None, b""));
    assert_eq!(response.status, 200);
    assert_eq!(
        serde_json::from_slice::<Value>(&response.body).unwrap(),
        json!({"ok": true})
    );
}

#[test]
fn unknown_paths_and_methods_are_not_found() {
    let mut store = store();
    for (method, url) in [
        ("GET", "/"),
        ("GET", "/v2/health"),
        ("PUT", &records_url(CHAIN)),
        ("POST", "/v1/health"),
    ] {
        assert_eq!(
            error(&handle(&mut store, &request(method, url, Some(TOKEN), b""))),
            (404, "not_found".into())
        );
    }
}

#[test]
fn the_first_write_creates_the_chain() {
    let mut store = store();
    let url = records_url(CHAIN);
    assert_eq!(
        error(&handle(&mut store, &request("GET", &url, Some(TOKEN), b""))),
        (404, "not_found".into())
    );
    let written = results(&push(
        &mut store,
        TOKEN,
        json!([{"id": id(1), "base": 0, "blob": "aa"}]),
    ));
    assert_eq!(
        written,
        vec![PushResult::Ok {
            id: id(1),
            version: 1
        }]
    );
    let page = pull(&mut store, "");
    assert_eq!(page.cursor, 1);
    assert!(!page.more);
    assert_eq!(page.records.len(), 1);
    assert_eq!(
        (
            page.records[0].id.as_str(),
            page.records[0].version,
            page.records[0].blob.as_str()
        ),
        (id(1).as_str(), 1, "aa")
    );
}

#[test]
fn a_wrong_or_missing_token_is_unauthorized() {
    let mut store = store();
    results(&push(&mut store, TOKEN, json!([])));
    let url = records_url(CHAIN);
    for token in [Some(OTHER), None, Some("not-hex")] {
        assert_eq!(
            error(&handle(&mut store, &request("GET", &url, token, b""))),
            (401, "unauthorized".into())
        );
        assert_eq!(
            error(&handle(
                &mut store,
                &request("DELETE", &format!("/v1/chains/{CHAIN}"), token, b"")
            ))
            .0,
            401
        );
    }
    assert_eq!(
        error(&push(
            &mut store,
            OTHER,
            json!([{"id": id(1), "base": 0, "blob": "aa"}])
        )),
        (401, "unauthorized".into())
    );
    let mut basic = request("GET", &url, None, b"");
    basic.authorization = Some(format!("Basic {TOKEN}"));
    assert_eq!(error(&handle(&mut store, &basic)).0, 401);
    // Nothing was written by the refused push.
    assert!(pull(&mut store, "").records.is_empty());
}

#[test]
fn malformed_requests_are_bad() {
    let mut store = store();
    let bad = [
        request("GET", "/v1/chains/XYZ/records", Some(TOKEN), b""),
        request("GET", &format!("{}?since=x", records_url(CHAIN)), Some(TOKEN), b""),
        request("GET", &format!("{}?limit=-1", records_url(CHAIN)), Some(TOKEN), b""),
        request("POST", &records_url(CHAIN), Some(TOKEN), b"{"),
        request("POST", &records_url(CHAIN), Some(TOKEN), br#"{"records": [{"id": "ab", "base": 0, "blob": ""}]}"#),
        request("POST", &records_url(CHAIN), Some(TOKEN), br#"{"records": [{"id": "1111111111111111111111111111111111111111111111111111111111111111", "base": 0, "blob": "zz"}]}"#),
    ];
    for request in &bad {
        assert_eq!(
            error(&handle(&mut store, request)),
            (400, "bad_request".into()),
            "{}",
            request.url
        );
    }
}

#[test]
fn pull_pages_follow_the_cursor() {
    let mut store = store();
    let writes: Vec<Value> = (1..=5)
        .map(|n| json!({"id": id(n), "base": 0, "blob": format!("0{n}")}))
        .collect();
    results(&push(&mut store, TOKEN, Value::Array(writes)));
    let first = pull(&mut store, "?limit=2");
    assert_eq!(
        first.records.iter().map(|r| r.version).collect::<Vec<_>>(),
        [1, 2]
    );
    assert_eq!((first.cursor, first.more), (2, true));
    let second = pull(&mut store, "?since=2&limit=2");
    assert_eq!(
        second.records.iter().map(|r| r.version).collect::<Vec<_>>(),
        [3, 4]
    );
    let last = pull(&mut store, "?since=4&limit=2");
    assert_eq!((last.records.len(), last.cursor, last.more), (1, 5, false));
    let empty = pull(&mut store, "?since=5");
    assert_eq!(
        (empty.records.len(), empty.cursor, empty.more),
        (0, 5, false)
    );
    // An update moves the record to the end of the sequence.
    results(&push(
        &mut store,
        TOKEN,
        json!([{"id": id(1), "base": 1, "blob": "ff"}]),
    ));
    let after = pull(&mut store, "?since=5");
    assert_eq!(
        (
            after.records[0].id.clone(),
            after.records[0].version,
            after.records[0].blob.clone()
        ),
        (id(1), 6, "ff".into())
    );
    // `limit` is clamped to the pull limit; zero still returns one record.
    store.limits.pull = 3;
    assert_eq!(pull(&mut store, "?limit=1000").records.len(), 3);
    assert_eq!(pull(&mut store, "?limit=0").records.len(), 1);
}

#[test]
fn pull_pages_end_at_the_byte_cap() {
    let mut store = store();
    // Four 3-byte records; a page may carry 7 bytes of blobs, so two.
    let writes: Vec<Value> = (1..=4)
        .map(|n| json!({"id": id(n), "base": 0, "blob": "010203"}))
        .collect();
    results(&push(&mut store, TOKEN, Value::Array(writes)));
    store.limits.pull_bytes = 7;
    let first = pull(&mut store, "");
    assert_eq!(
        (first.records.len(), first.cursor, first.more),
        (2, 2, true)
    );
    let last = pull(&mut store, "?since=2");
    assert_eq!((last.records.len(), last.cursor, last.more), (2, 4, false));
    // A record over the cap still comes, alone, so a device always gets on.
    store.limits.pull_bytes = 1;
    let alone = pull(&mut store, "?since=2");
    assert_eq!(
        (alone.records.len(), alone.cursor, alone.more),
        (1, 3, true)
    );
}

#[test]
fn compare_and_set_answers_conflicts_with_the_current_record() {
    let mut store = store();
    results(&push(
        &mut store,
        TOKEN,
        json!([{"id": id(1), "base": 0, "blob": "a1"}]),
    ));
    let written = results(&push(
        &mut store,
        TOKEN,
        json!([
            {"id": id(1), "base": 0, "blob": "b1"},
            {"id": id(2), "base": 0, "blob": "b2"},
            {"id": id(3), "base": 7, "blob": "c3"},
        ]),
    ));
    assert_eq!(
        written,
        vec![
            PushResult::Conflict {
                id: id(1),
                version: 1,
                blob: Some("a1".into())
            },
            PushResult::Ok {
                id: id(2),
                version: 2
            },
            PushResult::Conflict {
                id: id(3),
                version: 0,
                blob: None
            },
        ]
    );
    let written = results(&push(
        &mut store,
        TOKEN,
        json!([{"id": id(1), "base": 1, "blob": "c1"}]),
    ));
    assert_eq!(
        written,
        vec![PushResult::Ok {
            id: id(1),
            version: 3
        }]
    );
    let page = pull(&mut store, "");
    assert_eq!(page.records.len(), 2);
    assert_eq!(page.records[1].blob, "c1");
}

#[test]
fn a_push_naming_one_record_twice_is_refused() {
    let mut store = store();
    results(&push(
        &mut store,
        TOKEN,
        json!([{"id": id(1), "base": 0, "blob": "a1"}]),
    ));
    let twice =
        json!([{"id": id(1), "base": 0, "blob": "b1"}, {"id": id(1), "base": 0, "blob": "b1"}]);
    assert_eq!(
        error(&push(&mut store, TOKEN, twice)),
        (400, "bad_request".into())
    );
    assert_eq!(pull(&mut store, "").records.len(), 1);
}

#[test]
fn conflict_blobs_stop_at_the_response_cap() {
    let mut store = store();
    // Three 3-byte records; the response may carry 7 bytes of conflict blobs, so two.
    let writes: Vec<Value> = (1..=3)
        .map(|n| json!({"id": id(n), "base": 0, "blob": "010203"}))
        .collect();
    results(&push(&mut store, TOKEN, Value::Array(writes.clone())));
    store.limits.conflict_bytes = 7;
    let written = results(&push(&mut store, TOKEN, Value::Array(writes)));
    assert_eq!(
        written,
        vec![
            PushResult::Conflict {
                id: id(1),
                version: 1,
                blob: Some("010203".into())
            },
            PushResult::Conflict {
                id: id(2),
                version: 2,
                blob: Some("010203".into())
            },
            PushResult::Conflict {
                id: id(3),
                version: 3,
                blob: None
            },
        ]
    );
}

#[test]
fn limits_are_too_large() {
    let mut store = store();
    store.limits = Limits {
        blob: 4,
        body: 400,
        push: 2,
        pull: 500,
        pull_bytes: 8 << 20,
        chain_bytes: 10,
        chain_records: 3,
        conflict_bytes: 4 << 20,
    };
    let too_large = (413, "too_large".to_owned());
    assert_eq!(
        error(&push(
            &mut store,
            TOKEN,
            json!([{"id": id(1), "base": 0, "blob": "0102030405"}])
        )),
        too_large
    );
    let three: Vec<Value> = (1..=3)
        .map(|n| json!({"id": id(n), "base": 0, "blob": "00"}))
        .collect();
    assert_eq!(
        error(&push(&mut store, TOKEN, Value::Array(three))),
        too_large
    );
    let body = vec![b' '; 401];
    assert_eq!(
        error(&handle(
            &mut store,
            &request("POST", &records_url(CHAIN), Some(TOKEN), &body)
        )),
        too_large
    );
    // Chain bytes: 4 + 4 fit, 4 more do not, and the whole push is rolled back.
    results(&push(
        &mut store,
        TOKEN,
        json!([{"id": id(1), "base": 0, "blob": "01020304"}, {"id": id(2), "base": 0, "blob": "01020304"}]),
    ));
    assert_eq!(
        error(&push(
            &mut store,
            TOKEN,
            json!([{"id": id(3), "base": 0, "blob": "01"}, {"id": id(4), "base": 0, "blob": "01020304"}])
        )),
        too_large
    );
    assert_eq!(pull(&mut store, "").records.len(), 2);
    // Replacing a record counts its new size only.
    results(&push(
        &mut store,
        TOKEN,
        json!([{"id": id(1), "base": 1, "blob": "01"}]),
    ));
    // Chain records: a third fits, a fourth does not.
    results(&push(
        &mut store,
        TOKEN,
        json!([{"id": id(3), "base": 0, "blob": "01"}]),
    ));
    assert_eq!(
        error(&push(
            &mut store,
            TOKEN,
            json!([{"id": id(4), "base": 0, "blob": ""}])
        )),
        too_large
    );
}

#[test]
fn the_designed_limits() {
    let limits = Limits::default();
    assert_eq!(
        (
            limits.blob,
            limits.body,
            limits.push,
            limits.pull,
            limits.pull_bytes,
            limits.chain_bytes,
            limits.chain_records,
            limits.conflict_bytes
        ),
        (
            1 << 20,
            8 << 20,
            100,
            500,
            8 << 20,
            64 << 20,
            20_000,
            4 << 20
        )
    );
}

#[test]
fn delete_removes_the_chain_and_its_records() {
    let mut store = store();
    results(&push(
        &mut store,
        TOKEN,
        json!([{"id": id(1), "base": 0, "blob": "aa"}]),
    ));
    let chain_url = format!("/v1/chains/{CHAIN}");
    let deleted = handle(&mut store, &request("DELETE", &chain_url, Some(TOKEN), b""));
    assert_eq!((deleted.status, deleted.body.len()), (204, 0));
    assert_eq!(
        error(&handle(
            &mut store,
            &request("GET", &records_url(CHAIN), Some(TOKEN), b"")
        ))
        .0,
        410
    );
}

fn delete_chain(store: &mut Store) {
    results(&push(
        store,
        TOKEN,
        json!([{"id": id(1), "base": 0, "blob": "aa"}]),
    ));
    let deleted = handle(
        store,
        &request("DELETE", &format!("/v1/chains/{CHAIN}"), Some(TOKEN), b""),
    );
    assert_eq!(deleted.status, 204);
}

#[test]
fn delete_then_pull_is_gone() {
    let mut store = store();
    delete_chain(&mut store);
    let response = handle(
        &mut store,
        &request("GET", &records_url(CHAIN), Some(TOKEN), b""),
    );
    assert_eq!(error(&response), (410, "deleted".to_owned()));
    assert_eq!(response.body, br#"{"error":"deleted"}"#);
}

#[test]
fn delete_then_push_does_not_recreate() {
    let mut store = store();
    delete_chain(&mut store);
    for token in [TOKEN, OTHER] {
        let response = push(
            &mut store,
            token,
            json!([{"id": id(1), "base": 0, "blob": "bb"}]),
        );
        assert_eq!(error(&response), (410, "deleted".to_owned()));
    }
    // Nothing was created: the chain stays gone for a pull too.
    let pulled = handle(
        &mut store,
        &request("GET", &records_url(CHAIN), Some(TOKEN), b""),
    );
    assert_eq!(pulled.status, 410);
}

#[test]
fn delete_then_delete_is_gone() {
    let mut store = store();
    delete_chain(&mut store);
    let again = handle(
        &mut store,
        &request("DELETE", &format!("/v1/chains/{CHAIN}"), Some(TOKEN), b""),
    );
    assert_eq!(error(&again), (410, "deleted".to_owned()));
}

#[test]
fn deleted_answer_needs_no_token() {
    let mut store = store();
    delete_chain(&mut store);
    for token in [Some(OTHER), None] {
        let response = handle(&mut store, &request("GET", &records_url(CHAIN), token, b""));
        assert_eq!(response.status, 410);
    }
}

#[test]
fn a_store_file_keeps_its_records() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("sync.sqlite");
    {
        let mut store = Store::open(&path).unwrap();
        results(&push(
            &mut store,
            TOKEN,
            json!([{"id": id(1), "base": 0, "blob": "aa"}]),
        ));
    }
    let mut store = Store::open(&path).unwrap();
    assert_eq!(pull(&mut store, "").records.len(), 1);
}

#[test]
fn deleted_chains_survive_a_restart() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("sync.sqlite");
    {
        let mut store = Store::open(&path).unwrap();
        delete_chain(&mut store);
    }
    let mut store = Store::open(&path).unwrap();
    let pulled = handle(
        &mut store,
        &request("GET", &records_url(CHAIN), Some(TOKEN), b""),
    );
    assert_eq!(error(&pulled), (410, "deleted".to_owned()));
    let pushed = push(
        &mut store,
        TOKEN,
        json!([{"id": id(1), "base": 0, "blob": "bb"}]),
    );
    assert_eq!(error(&pushed), (410, "deleted".to_owned()));
}

#[test]
fn a_database_with_only_the_old_tables_opens() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("old.sqlite");
    {
        let conn = rusqlite::Connection::open(&path).unwrap();
        conn.execute_batch(
            "CREATE TABLE chains  (chain BLOB PRIMARY KEY, auth_hash BLOB NOT NULL, seq INTEGER NOT NULL,
                                   bytes INTEGER NOT NULL, created INTEGER NOT NULL);
             CREATE TABLE records (chain BLOB NOT NULL, id BLOB NOT NULL, version INTEGER NOT NULL,
                                   blob BLOB NOT NULL, PRIMARY KEY (chain, id));",
        )
        .unwrap();
    }
    let mut store = Store::open(&path).unwrap();
    delete_chain(&mut store);
    drop(store);
    let conn = rusqlite::Connection::open(&path).unwrap();
    let rows: i64 = conn
        .query_row("SELECT COUNT(*) FROM deleted_chains", [], |row| row.get(0))
        .unwrap();
    assert_eq!(rows, 1);
}
