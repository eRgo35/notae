//! Sync setup helpers shared by both hosts: the QR code that carries a server address and a sync
//! code, and the check of a typed server address.

mod address;
mod qr;

pub use address::check_address;
pub use qr::{QrMatrix, QrPayload, parse_payload, payload, qr_decode, qr_encode};
