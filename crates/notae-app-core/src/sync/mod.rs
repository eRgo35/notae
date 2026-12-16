//! Sync in the core: the setup helpers shared by both hosts (the QR code that carries a server
//! address and a sync code, the check of a typed server address), the mapping of the stores to
//! sync records, and `sync-state.json`.

mod address;
mod engine;
mod qr;
mod records;
mod state;

pub use address::check_address;
pub use engine::{
    FOREGROUND_INTERVAL_MS, HttpRequest, HttpResponse, SyncEngine, SyncError, SyncInfo,
    SyncOutcome, SyncPhase, SyncTrigger,
};
pub use qr::{QrMatrix, QrPayload, parse_payload, payload, qr_decode, qr_encode};
pub use records::{
    Applied, Changed, LocalRecord, SCORE_DRAWING_PREFIX, SETTINGS_KEY, SyncStores, data_hash,
};
pub use state::{Seen, SyncKinds, SyncState, Tombstone};
