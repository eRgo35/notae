//! QR codec, payload and server-address rules of the sync setup.

use notae_app_core::sync::{QrMatrix, check_address, parse_payload, payload, qr_decode, qr_encode};
use notae_sync::SyncCode;

const SCALE: usize = 4;
const QUIET: usize = 4;

/// Renders a matrix as a gray image: 0 dark, 255 light, 4 px per module, 4-module quiet zone.
fn render(m: &QrMatrix) -> (Vec<u8>, u32, u32) {
    let size = m.size as usize;
    let side = (size + 2 * QUIET) * SCALE;
    let mut gray = vec![255u8; side * side];
    for y in 0..size {
        for x in 0..size {
            if m.dark[y * size + x] {
                for dy in 0..SCALE {
                    for dx in 0..SCALE {
                        gray[((y + QUIET) * SCALE + dy) * side + (x + QUIET) * SCALE + dx] = 0;
                    }
                }
            }
        }
    }
    (gray, side as u32, side as u32)
}

#[test]
fn qr_round_trip() {
    let m = qr_encode("https://sync.notae.c2yz.com", &[7; 32]).unwrap();
    let (gray, w, h) = render(&m);
    let got = qr_decode(&gray, w, h).unwrap();
    assert_eq!(got.server, "https://sync.notae.c2yz.com");
    assert_eq!(got.words, SyncCode::from_seed([7; 32]).words());
}

#[test]
fn qr_decode_ignores_other_codes() {
    let code = qrcode::QrCode::new(b"https://example.com").unwrap();
    let size = code.width();
    let m = QrMatrix {
        size: size as u32,
        dark: code
            .to_colors()
            .iter()
            .map(|c| *c == qrcode::Color::Dark)
            .collect(),
    };
    let (gray, w, h) = render(&m);
    assert!(qr_decode(&gray, w, h).is_none());
}

#[test]
fn payload_rejects_bad_seed_and_scheme() {
    let hex = "07".repeat(32);
    assert!(parse_payload("notae-sync:1:https://a.b#zz").is_none());
    assert!(parse_payload(&format!("notae-sync:2:https://a.b#{hex}")).is_none());
    assert!(parse_payload(&format!("notae-sync:1:ftp://a.b#{hex}")).is_none());
    let ok = parse_payload(&payload("https://a.b", &[7; 32])).unwrap();
    assert_eq!(ok.server, "https://a.b");
}

#[test]
fn address_rules() {
    assert_eq!(
        check_address("https://sync.notae.c2yz.com/").as_deref(),
        Some("https://sync.notae.c2yz.com")
    );
    assert_eq!(
        check_address("http://10.0.2.2:8788").as_deref(),
        Some("http://10.0.2.2:8788")
    );
    for bad in [
        "http://example.com",
        "https://u@h",
        "https://h/path",
        "https://h?x",
        "https://h#f",
        "",
    ] {
        assert!(check_address(bad).is_none(), "{bad}");
    }
}

#[test]
fn qr_decode_refuses_empty_dimensions() {
    assert!(qr_decode(&[], 0, 5).is_none());
    assert!(qr_decode(&[], 5, 0).is_none());
    assert!(qr_decode(&[], 0, 0).is_none());
}

#[test]
fn address_host_rules() {
    for bad in [
        "https://h\u{0}",
        "https://h\x7f",
        "https://exämple.com",
        "https://h%2f",
        "https://a..b",
        "https://h;x",
        "https://.h",
        "https://h.",
        "https://-h",
        "https://h-",
        "https://[::1]",
    ] {
        assert!(check_address(bad).is_none(), "{bad:?}");
    }
}

#[test]
fn address_is_lowercased() {
    assert_eq!(
        check_address("HTTPS://Sync.Example.com").as_deref(),
        Some("https://sync.example.com")
    );
    assert_eq!(
        check_address("HTTP://LocalHost:1").as_deref(),
        Some("http://localhost:1")
    );
}

#[test]
fn address_port_rules() {
    assert!(check_address("https://h:0").is_none());
    assert!(check_address("https://h:99999").is_none());
    assert_eq!(
        check_address("https://h:8443").as_deref(),
        Some("https://h:8443")
    );
}

#[test]
fn payload_refuses_padded_server() {
    let hex = "07".repeat(32);
    assert!(parse_payload(&format!("notae-sync:1: https://a.b#{hex}")).is_none());
    assert!(parse_payload(&format!("notae-sync:1:https://a.b #{hex}")).is_none());
}
