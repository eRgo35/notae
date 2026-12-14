//! Records: the plaintext envelope and its encryption with XChaCha20-Poly1305.

use chacha20poly1305::aead::{Aead, KeyInit, Payload};
use chacha20poly1305::{XChaCha20Poly1305, XNonce};
use serde::{Deserialize, Serialize};

use crate::keys::DOMAIN;
use crate::{ChainKeys, Error, hex};

/// The length of the random nonce at the start of a blob.
const NONCE_LEN: usize = 24;

/// What a record holds; the natural key of each is in the design's record model.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Kind {
    /// A favorite score, keyed by its content key.
    Favorite,
    /// A set with its set notes, keyed by its set id.
    Set,
    /// A score note, keyed by the score's content key.
    ScoreNote,
    /// A drawing on a set's piece, keyed by `<set id>/<item id>`.
    Drawing,
    /// One opened score, keyed by its content key: one record per score, holding its last known
    /// path and when it was opened.
    Recent,
    /// The settings that follow the user across devices; one record per chain, keyed `settings`.
    Settings,
}

impl Kind {
    /// The name in the envelope, and the kind part of the record id.
    pub fn as_str(self) -> &'static str {
        match self {
            Kind::Favorite => "favorite",
            Kind::Set => "set",
            Kind::ScoreNote => "score_note",
            Kind::Drawing => "drawing",
            Kind::Recent => "recent",
            Kind::Settings => "settings",
        }
    }
}

/// The plaintext of a record, as JSON:
/// `{"schema": 1, "kind": …, "key": …, "modified": <unix ms>, "deleted": false, "data": …}`.
/// A deletion (tombstone) has `"deleted": true` and no `data`. The record id is made from `kind`
/// and `key`, and [`ChainKeys::open_envelope`] checks that it is, so a record cannot be moved
/// under another key.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Envelope {
    /// The envelope's format, 1.
    pub schema: u32,
    /// What the record holds.
    pub kind: Kind,
    /// The natural key of the item (see the design's record model).
    #[serde(default)]
    pub key: String,
    /// When the device that wrote it last changed it, in unix milliseconds by that device's clock.
    pub modified: i64,
    /// Whether this is a tombstone.
    pub deleted: bool,
    /// The record's content; `None` in a tombstone.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub data: Option<serde_json::Value>,
}

impl Envelope {
    /// A record with content.
    pub fn new(kind: Kind, key: &str, modified: i64, data: serde_json::Value) -> Self {
        Self {
            schema: 1,
            kind,
            key: key.to_owned(),
            modified,
            deleted: false,
            data: Some(data),
        }
    }

    /// A deletion.
    pub fn tombstone(kind: Kind, key: &str, modified: i64) -> Self {
        Self {
            schema: 1,
            kind,
            key: key.to_owned(),
            modified,
            deleted: true,
            data: None,
        }
    }

    /// Whether this (the device's copy) wins a conflict over `server`'s copy: the newer `modified`
    /// wins, and a tie goes to the server.
    pub fn wins_over(&self, server: &Envelope) -> bool {
        self.modified > server.modified
    }
}

impl ChainKeys {
    /// Encrypts `plaintext` for the record `record_id` (64 hex):
    /// `nonce (24 random bytes) || ciphertext+tag`, with
    /// `AAD = "notae-sync v1" || chain id || record id`, so the blob opens nowhere else.
    pub fn seal(&self, record_id: &str, plaintext: &[u8]) -> Result<Vec<u8>, Error> {
        let aad = self.aad(record_id)?;
        let mut nonce = [0u8; NONCE_LEN];
        getrandom::fill(&mut nonce).map_err(|e| Error::Random(e.to_string()))?;
        let sealed = self
            .cipher()
            .encrypt(
                &XNonce::from(nonce),
                Payload {
                    msg: plaintext,
                    aad: &aad,
                },
            )
            .map_err(|_| Error::Seal)?;
        let mut blob = Vec::with_capacity(NONCE_LEN + sealed.len());
        blob.extend_from_slice(&nonce);
        blob.extend_from_slice(&sealed);
        Ok(blob)
    }

    /// Decrypts a blob of the record `record_id`. Fails if any byte changed, or if the blob
    /// belongs to another record or another chain.
    pub fn open(&self, record_id: &str, blob: &[u8]) -> Result<Vec<u8>, Error> {
        let aad = self.aad(record_id)?;
        let (Some(nonce), Some(sealed)) = (blob.get(..NONCE_LEN), blob.get(NONCE_LEN..)) else {
            return Err(Error::Open);
        };
        let nonce = XNonce::try_from(nonce).map_err(|_| Error::Open)?;
        self.cipher()
            .decrypt(
                &nonce,
                Payload {
                    msg: sealed,
                    aad: &aad,
                },
            )
            .map_err(|_| Error::Open)
    }

    /// The record id and blob of `envelope`, named by its kind and key.
    pub fn seal_envelope(&self, envelope: &Envelope) -> Result<(String, Vec<u8>), Error> {
        let id = self.record_id(envelope.kind.as_str(), &envelope.key);
        let json = serde_json::to_vec(envelope).map_err(|e| Error::Json(e.to_string()))?;
        let blob = self.seal(&id, &json)?;
        Ok((id, blob))
    }

    /// The envelope in a blob of the record `record_id`. An envelope whose kind and key do not
    /// name `record_id` is [`Error::Open`]: a peer sealed it under another record's id.
    pub fn open_envelope(&self, record_id: &str, blob: &[u8]) -> Result<Envelope, Error> {
        let json = self.open(record_id, blob)?;
        let envelope: Envelope =
            serde_json::from_slice(&json).map_err(|e| Error::Json(e.to_string()))?;
        if self.record_id(envelope.kind.as_str(), &envelope.key) != record_id {
            return Err(Error::Open);
        }
        Ok(envelope)
    }

    fn cipher(&self) -> XChaCha20Poly1305 {
        XChaCha20Poly1305::new(&self.encrypt_key.into())
    }

    fn aad(&self, record_id: &str) -> Result<Vec<u8>, Error> {
        let mut aad = DOMAIN.to_vec();
        aad.extend_from_slice(&self.chain_id);
        aad.extend_from_slice(&hex::decode(record_id)?);
        Ok(aad)
    }
}

#[cfg(test)]
mod tests {
    use serde_json::json;

    use super::*;
    use crate::SyncCode;

    fn keys(byte: u8) -> ChainKeys {
        ChainKeys::derive(&SyncCode::from_seed([byte; 32]))
    }

    #[test]
    fn seal_and_open_round_trip() {
        let keys = keys(1);
        let id = keys.record_id("score_note", "k1");
        let blob = keys.seal(&id, b"hello").unwrap();
        assert_eq!(blob.len(), 24 + 5 + 16);
        assert_eq!(keys.open(&id, &blob).unwrap(), b"hello");
        // A fresh nonce every time.
        assert_ne!(blob, keys.seal(&id, b"hello").unwrap());
    }

    #[test]
    fn any_changed_byte_fails() {
        let keys = keys(1);
        let id = keys.record_id("favorite", "k1");
        let blob = keys.seal(&id, b"some plaintext").unwrap();
        for i in 0..blob.len() {
            let mut bad = blob.clone();
            bad[i] ^= 0x01;
            assert_eq!(keys.open(&id, &bad), Err(Error::Open), "byte {i}");
        }
        assert_eq!(keys.open(&id, &blob[..blob.len() - 1]), Err(Error::Open));
        assert_eq!(keys.open(&id, &blob[..10]), Err(Error::Open));
    }

    #[test]
    fn aad_binds_the_record_and_the_chain() {
        let a = keys(1);
        let id = a.record_id("favorite", "k1");
        let blob = a.seal(&id, b"x").unwrap();
        assert_eq!(
            a.open(&a.record_id("favorite", "k2"), &blob),
            Err(Error::Open)
        );
        assert_eq!(keys(2).open(&id, &blob), Err(Error::Open));
        assert_eq!(a.open("not hex", &blob), Err(Error::Hex));
    }

    #[test]
    fn envelope_json_has_the_designed_shape() {
        let note = Envelope::new(
            Kind::ScoreNote,
            "k1",
            1_700_000_000_000,
            json!({"text": "slower"}),
        );
        assert_eq!(
            serde_json::to_value(&note).unwrap(),
            json!({"schema": 1, "kind": "score_note", "key": "k1", "modified": 1_700_000_000_000_i64, "deleted": false, "data": {"text": "slower"}})
        );
        let gone = Envelope::tombstone(Kind::Drawing, "s1/i1", 5);
        assert_eq!(
            serde_json::to_value(&gone).unwrap(),
            json!({"schema": 1, "kind": "drawing", "key": "s1/i1", "modified": 5, "deleted": true})
        );
        let keyless: Envelope = serde_json::from_value(
            json!({"schema": 1, "kind": "favorite", "modified": 5, "deleted": true}),
        )
        .unwrap();
        assert_eq!(keyless.key, "");
    }

    #[test]
    fn envelopes_seal_under_their_kind_and_key() {
        let keys = keys(3);
        let set = Envelope::new(Kind::Set, "set-1", 10, json!({"name": "Advent"}));
        let (id, blob) = keys.seal_envelope(&set).unwrap();
        assert_eq!(id, keys.record_id("set", "set-1"));
        assert_eq!(keys.open_envelope(&id, &blob).unwrap(), set);
        let not_json = keys.seal(&id, b"{").unwrap();
        assert!(matches!(
            keys.open_envelope(&id, &not_json),
            Err(Error::Json(_))
        ));
    }

    #[test]
    fn an_envelope_under_another_records_id_does_not_open() {
        let keys = keys(3);
        // A peer seals set-2's envelope under set-1's id, to move it under another key.
        let id = keys.record_id("set", "set-1");
        let moved = Envelope::new(Kind::Set, "set-2", 10, json!({"name": "Advent"}));
        let blob = keys
            .seal(&id, &serde_json::to_vec(&moved).unwrap())
            .unwrap();
        assert_eq!(keys.open_envelope(&id, &blob), Err(Error::Open));
        // The kind is part of the id too.
        let renamed = Envelope::new(Kind::ScoreNote, "set-1", 10, json!({}));
        let blob = keys
            .seal(&id, &serde_json::to_vec(&renamed).unwrap())
            .unwrap();
        assert_eq!(keys.open_envelope(&id, &blob), Err(Error::Open));
    }

    #[test]
    fn newer_modified_wins_and_ties_go_to_the_server() {
        let mine = Envelope::tombstone(Kind::Favorite, "k", 20);
        assert!(mine.wins_over(&Envelope::tombstone(Kind::Favorite, "k", 19)));
        assert!(!mine.wins_over(&Envelope::tombstone(Kind::Favorite, "k", 20)));
        assert!(!mine.wins_over(&Envelope::tombstone(Kind::Favorite, "k", 21)));
    }

    #[test]
    fn settings_kind_is_named_settings() {
        assert_eq!(Kind::Settings.as_str(), "settings");
    }

    #[test]
    fn kind_names_match_serde() {
        for kind in [
            Kind::Favorite,
            Kind::Set,
            Kind::ScoreNote,
            Kind::Drawing,
            Kind::Recent,
            Kind::Settings,
        ] {
            assert_eq!(serde_json::to_value(kind).unwrap(), json!(kind.as_str()));
        }
    }
}
