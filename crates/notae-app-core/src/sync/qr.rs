use notae_sync::{SyncCode, hex};
use qrcode::{Color, EcLevel, QrCode};
use serde::Serialize;

use super::check_address;

const PREFIX: &str = "notae-sync:1:";

/// A QR code as a square of modules, row-major, `true` for a dark one. No quiet zone.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, uniffi::Record)]
pub struct QrMatrix {
    /// Modules per side.
    pub size: u32,
    /// `size * size` modules, row by row, `true` for dark.
    pub dark: Vec<bool>,
}

/// What a scanned code carries: the server address and the sync code as 24 words.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, uniffi::Record)]
pub struct QrPayload {
    /// The normalised server origin.
    pub server: String,
    /// The 24 words of the sync code.
    pub words: String,
}

/// The text of the QR code: `notae-sync:1:<server url>#<64 lowercase hex seed>`.
pub fn payload(server: &str, seed: &[u8; 32]) -> String {
    format!("{PREFIX}{server}#{}", hex::encode(seed))
}

/// Reads a scanned text; anything but a valid payload with a valid server address is `None`.
pub fn parse_payload(text: &str) -> Option<QrPayload> {
    let (server, seed_hex) = text.strip_prefix(PREFIX)?.rsplit_once('#')?;
    if server != server.trim() {
        return None;
    }
    let server = check_address(server)?;
    if seed_hex.len() != 64
        || !seed_hex
            .bytes()
            .all(|b| matches!(b, b'0'..=b'9' | b'a'..=b'f'))
    {
        return None;
    }
    let seed: [u8; 32] = hex::decode(seed_hex).ok()?.try_into().ok()?;
    Some(QrPayload {
        server,
        words: SyncCode::from_seed(seed).words(),
    })
}

/// The QR code of [`payload`] at error-correction level M.
pub fn qr_encode(server: &str, seed: &[u8; 32]) -> Option<QrMatrix> {
    let code = QrCode::with_error_correction_level(payload(server, seed), EcLevel::M).ok()?;
    Some(QrMatrix {
        size: u32::try_from(code.width()).ok()?,
        dark: code
            .to_colors()
            .into_iter()
            .map(|c| c == Color::Dark)
            .collect(),
    })
}

/// Finds a Notae sync code in an 8-bit grayscale image (row-major, `width * height` bytes).
/// Other QR codes in the picture are skipped.
pub fn qr_decode(gray: &[u8], width: u32, height: u32) -> Option<QrPayload> {
    let (w, h) = (usize::try_from(width).ok()?, usize::try_from(height).ok()?);
    if w == 0 || h == 0 || w.checked_mul(h)? != gray.len() {
        return None;
    }
    let mut image = rqrr::PreparedImage::prepare_from_greyscale(w, h, |x, y| gray[y * w + x]);
    image
        .detect_grids()
        .into_iter()
        .find_map(|grid| parse_payload(&grid.decode().ok()?.1))
}
