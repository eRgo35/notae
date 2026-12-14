//! End-to-end encrypted sync for Notae, in the style of Brave Sync v2.
//!
//! A chain is joined with one [`SyncCode`] (24 BIP-39 words). From it [`ChainKeys`] derives the
//! chain id, the bearer token the server checks, the key that names records and the key that
//! encrypts them. The server stores only `{id, version, blob}` and never sees plaintext.
//!
//! The crate does no I/O, so it builds for Android and for `wasm32-unknown-unknown`; the hosts send
//! the requests described by the [`wire`] types. See
//! `docs/superpowers/specs/2026-12-13-sync-server-prototype-design.md`.

mod code;
pub mod hex;
mod keys;
mod record;
pub mod wire;
mod wordlist;

pub use code::SyncCode;
pub use keys::ChainKeys;
pub use record::{Envelope, Kind};

/// Everything that can go wrong in this crate.
#[derive(Debug, thiserror::Error, PartialEq, Eq)]
pub enum Error {
    /// The sync code does not have 24 words.
    #[error("a sync code has 24 words, not {0}")]
    WordCount(usize),
    /// A word of the sync code is not in the word list.
    #[error("\"{0}\" is not a sync code word")]
    UnknownWord(String),
    /// The words do not end with the right checksum (a typo, or words in the wrong order).
    #[error("the sync code's checksum does not match")]
    Checksum,
    /// A hex string is malformed (odd length, uppercase or not hex).
    #[error("not lowercase hex")]
    Hex,
    /// A blob does not open: a byte changed, or it belongs to another record or chain.
    #[error("the record does not open with this chain's key")]
    Open,
    /// Encryption failed (the plaintext is too long for XChaCha20-Poly1305).
    #[error("the record could not be sealed")]
    Seal,
    /// A record's plaintext is not a valid envelope.
    #[error("not a record envelope: {0}")]
    Json(String),
    /// The OS (or the browser) gave no random bytes.
    #[error("no random bytes: {0}")]
    Random(String),
}
