//! End to end: the server on an ephemeral port, two devices that hold one sync code, and a third
//! that holds another. HTTP is written by hand over `std::net::TcpStream`.

use std::collections::{BTreeMap, BTreeSet};
use std::io::{Read, Write};
use std::net::{SocketAddr, TcpListener, TcpStream};
use std::thread;
use std::time::Duration;

use notae_sync::wire::{PullResponse, PushResponse, PushResult};
use notae_sync::{ChainKeys, Envelope, Kind, SyncCode, hex};
use notae_sync_server::{Store, serve};
use serde_json::{Value, json};

/// One HTTP/1.0 exchange; returns the status and the body.
fn call(
    addr: SocketAddr,
    method: &str,
    path: &str,
    token: &str,
    body: Option<&Value>,
) -> (u16, Vec<u8>) {
    let body = body
        .map(|b| serde_json::to_vec(b).unwrap())
        .unwrap_or_default();
    let mut stream = TcpStream::connect(addr).unwrap();
    write!(
        stream,
        "{method} {path} HTTP/1.0\r\nHost: {addr}\r\nAuthorization: Bearer {token}\r\nContent-Length: {}\r\n\r\n",
        body.len()
    )
    .unwrap();
    stream.write_all(&body).unwrap();
    let mut response = Vec::new();
    stream.read_to_end(&mut response).unwrap();
    let split = response.windows(4).position(|w| w == b"\r\n\r\n").unwrap();
    let head = String::from_utf8_lossy(&response[..split]).into_owned();
    let status = head.split(' ').nth(1).unwrap().parse().unwrap();
    (status, response[split + 4..].to_vec())
}

/// A device: its copy of each record (by natural key), the server version it last saw, and the
/// records it changed since its last push.
struct Device {
    addr: SocketAddr,
    keys: ChainKeys,
    cursor: u64,
    records: BTreeMap<(Kind, String), (Envelope, u64)>,
    changed: BTreeSet<(Kind, String)>,
}

impl Device {
    fn join(addr: SocketAddr, words: &str) -> Self {
        let keys = ChainKeys::derive(&SyncCode::parse(words).unwrap());
        Self {
            addr,
            keys,
            cursor: 0,
            records: BTreeMap::new(),
            changed: BTreeSet::new(),
        }
    }

    fn records_path(&self) -> String {
        format!("/v1/chains/{}/records", self.keys.chain_id())
    }

    fn edit(&mut self, kind: Kind, key: &str, envelope: Envelope) {
        let k = (kind, key.to_owned());
        let base = self.records.get(&k).map_or(0, |(_, base)| *base);
        self.records.insert(k.clone(), (envelope, base));
        self.changed.insert(k);
    }

    fn get(&self, kind: Kind, key: &str) -> Option<&Envelope> {
        self.records
            .get(&(kind, key.to_owned()))
            .map(|(envelope, _)| envelope)
    }

    /// Pushes every changed record; on a conflict keeps the newer `modified` and, if that is its
    /// own copy, pushes again from the server's version. Returns the number of conflicts.
    fn push(&mut self) -> usize {
        let mut conflicts = 0;
        while !self.changed.is_empty() {
            let keys: Vec<_> = std::mem::take(&mut self.changed).into_iter().collect();
            let mut writes = Vec::new();
            for key in &keys {
                let (envelope, base) = &self.records[key];
                let (id, blob) = self.keys.seal_envelope(envelope, &key.1).unwrap();
                writes.push(json!({"id": id, "base": base, "blob": hex::encode(&blob)}));
            }
            let (status, body) = call(
                self.addr,
                "POST",
                &self.records_path(),
                &self.keys.auth_token(),
                Some(&json!({"records": writes})),
            );
            assert_eq!(status, 200, "{}", String::from_utf8_lossy(&body));
            let results = serde_json::from_slice::<PushResponse>(&body)
                .unwrap()
                .results;
            for (key, result) in keys.into_iter().zip(results) {
                match result {
                    PushResult::Ok { version, .. } => {
                        self.records.get_mut(&key).unwrap().1 = version
                    }
                    PushResult::Conflict { id, version, blob } => {
                        conflicts += 1;
                        // Every conflict here fits the response's blob cap.
                        let blob = hex::decode(&blob.unwrap()).unwrap();
                        let server = self.keys.open_envelope(&id, &blob).unwrap();
                        let entry = self.records.get_mut(&key).unwrap();
                        if entry.0.wins_over(&server) {
                            entry.1 = version;
                            self.changed.insert(key);
                        } else {
                            *entry = (server, version);
                        }
                    }
                }
            }
        }
        conflicts
    }

    /// Pulls every page since the cursor and applies it; a record changed here and not pushed
    /// keeps the newer `modified`.
    fn pull(&mut self) -> u16 {
        loop {
            let path = format!("{}?since={}&limit=2", self.records_path(), self.cursor);
            let (status, body) = call(self.addr, "GET", &path, &self.keys.auth_token(), None);
            if status != 200 {
                return status;
            }
            let page: PullResponse = serde_json::from_slice(&body).unwrap();
            for record in page.records {
                let server = self
                    .keys
                    .open_envelope(&record.id, &hex::decode(&record.blob).unwrap())
                    .unwrap();
                let key = self
                    .records
                    .keys()
                    .find(|(kind, natural)| {
                        *kind == server.kind
                            && self.keys.record_id(kind.as_str(), natural) == record.id
                    })
                    .cloned()
                    .unwrap_or_else(|| (server.kind, natural_key(&server)));
                let mine = self.records.get(&key);
                if self.changed.contains(&key)
                    && mine.is_some_and(|(local, _)| local.wins_over(&server))
                {
                    self.records.get_mut(&key).unwrap().1 = record.version;
                } else {
                    self.records.insert(key, (server, record.version));
                }
            }
            self.cursor = page.cursor;
            if !page.more {
                return 200;
            }
        }
    }
}

/// The natural key a record carries in its data, as the core will (here `data.key`).
fn natural_key(envelope: &Envelope) -> String {
    envelope
        .data
        .as_ref()
        .and_then(|d| d["key"].as_str())
        .unwrap_or_default()
        .to_owned()
}

fn note(key: &str, text: &str, modified: i64) -> Envelope {
    Envelope::new(Kind::ScoreNote, modified, json!({"key": key, "text": text}))
}

#[test]
fn two_devices_converge_and_a_third_code_sees_nothing() {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let addr = listener.local_addr().unwrap();
    thread::spawn(move || {
        serve(
            listener,
            Store::in_memory().unwrap(),
            2,
            Duration::from_secs(5),
        )
    });

    let code = SyncCode::generate().unwrap();
    let mut a = Device::join(addr, &code.words());
    let mut b = Device::join(addr, &code.words().to_uppercase());
    assert_eq!(
        a.pull(),
        404,
        "the chain does not exist before its first write"
    );

    // A starts the chain with a favorite and three notes.
    a.edit(
        Kind::Favorite,
        "k1",
        Envelope::new(
            Kind::Favorite,
            1_000,
            json!({"key": "k1", "starred": 1_000}),
        ),
    );
    for n in 1..=3 {
        a.edit(
            Kind::ScoreNote,
            &format!("k{n}"),
            note(&format!("k{n}"), "v1", 1_000),
        );
    }
    assert_eq!(a.push(), 0);
    assert_eq!(b.pull(), 200);
    assert_eq!(b.records, a.records);

    // Both edit k1's note offline; B's edit is newer. A pushes first, B conflicts and wins.
    a.edit(Kind::ScoreNote, "k1", note("k1", "from A", 2_000));
    b.edit(Kind::ScoreNote, "k1", note("k1", "from B", 3_000));
    // Both edit k2's note; A's edit is newer. B conflicts and takes A's.
    a.edit(Kind::ScoreNote, "k2", note("k2", "from A", 5_000));
    b.edit(Kind::ScoreNote, "k2", note("k2", "from B", 4_000));
    // A deletes the favorite while B, offline, leaves it alone.
    a.edit(
        Kind::Favorite,
        "k1",
        Envelope::tombstone(Kind::Favorite, 6_000),
    );
    assert_eq!(a.push(), 0);
    assert_eq!(b.push(), 2);
    assert_eq!(
        b.get(Kind::ScoreNote, "k1").unwrap().data.as_ref().unwrap()["text"],
        "from B"
    );
    assert_eq!(
        b.get(Kind::ScoreNote, "k2").unwrap().data.as_ref().unwrap()["text"],
        "from A"
    );

    assert_eq!(a.pull(), 200);
    assert_eq!(b.pull(), 200);
    assert_eq!(a.records, b.records);
    assert!(a.get(Kind::Favorite, "k1").unwrap().deleted);
    assert_eq!(
        a.get(Kind::ScoreNote, "k3").unwrap().data.as_ref().unwrap()["text"],
        "v1"
    );

    // A third code reaches nothing and cannot open the chain's blobs.
    let mut c = Device::join(addr, &SyncCode::generate().unwrap().words());
    assert_eq!(c.pull(), 404);
    let (status, body) = call(addr, "GET", &a.records_path(), &c.keys.auth_token(), None);
    assert_eq!(status, 401, "{}", String::from_utf8_lossy(&body));
    let (_, body) = call(addr, "GET", &a.records_path(), &a.keys.auth_token(), None);
    let page: PullResponse = serde_json::from_slice(&body).unwrap();
    let record = &page.records[0];
    assert!(
        c.keys
            .open(&record.id, &hex::decode(&record.blob).unwrap())
            .is_err()
    );

    // Leaving deletes the chain for everyone.
    assert_eq!(
        call(
            addr,
            "DELETE",
            &format!("/v1/chains/{}", a.keys.chain_id()),
            &a.keys.auth_token(),
            None
        )
        .0,
        204
    );
    assert_eq!(b.pull(), 410);
}
