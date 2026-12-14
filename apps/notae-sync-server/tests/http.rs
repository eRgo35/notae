//! The HTTP layer against slow and oversized clients: a slow client holds a worker only until
//! the request deadline, and bodies that cannot be accepted are refused before they are read.

#![allow(
    clippy::disallowed_methods,
    reason = "host-only timing tests; the server never runs on wasm32"
)]

use std::io::{Read, Write};
use std::net::{SocketAddr, TcpListener, TcpStream};
use std::thread;
use std::time::{Duration, Instant};

use notae_sync_server::{Store, serve};

const DEADLINE: Duration = Duration::from_millis(300);

/// A server with one worker, so a stuck worker would block every other request.
fn server() -> SocketAddr {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let addr = listener.local_addr().unwrap();
    thread::spawn(move || serve(listener, Store::in_memory().unwrap(), 1, DEADLINE));
    addr
}

/// Sends `bytes` and returns the whole response and how long it took.
fn exchange(addr: SocketAddr, bytes: &[u8]) -> (String, Duration) {
    let start = Instant::now();
    let mut stream = TcpStream::connect(addr).unwrap();
    stream
        .set_read_timeout(Some(Duration::from_secs(5)))
        .unwrap();
    stream.write_all(bytes).unwrap();
    let mut response = Vec::new();
    stream.read_to_end(&mut response).unwrap();
    (
        String::from_utf8_lossy(&response).into_owned(),
        start.elapsed(),
    )
}

fn status(response: &str) -> &str {
    response.split(' ').nth(1).unwrap_or("")
}

#[test]
fn a_silent_body_times_out() {
    let addr = server();
    let (response, took) = exchange(
        addr,
        b"POST /v1/chains/00/records HTTP/1.1\r\nContent-Length: 10\r\n\r\n",
    );
    assert_eq!(status(&response), "408", "{response}");
    assert!(response.ends_with(r#"{"error":"timeout"}"#));
    assert!(took < Duration::from_secs(2), "{took:?}");
}

#[test]
fn a_slow_head_times_out() {
    let addr = server();
    let (response, _) = exchange(addr, b"GET /v1/hea");
    assert_eq!(status(&response), "408", "{response}");
}

#[test]
fn a_stalled_client_does_not_block_the_worker_for_long() {
    let addr = server();
    // Connects, sends half a head, and keeps the connection open.
    let mut stalled = TcpStream::connect(addr).unwrap();
    stalled.write_all(b"GET /v1/health HTTP/1.1\r\n").unwrap();
    let (response, took) = exchange(addr, b"GET /v1/health HTTP/1.1\r\n\r\n");
    assert_eq!(status(&response), "200", "{response}");
    assert!(took < Duration::from_secs(2), "{took:?}");
    drop(stalled);
}

#[test]
fn bodies_are_refused_before_they_are_read() {
    let addr = server();
    // None of these sends a body: each answer comes without the server waiting for one.
    for (head, expected) in [
        (
            "GET /v1/health HTTP/1.1\r\nContent-Length: 5\r\n\r\n",
            "400",
        ),
        (
            "DELETE /v1/chains/00 HTTP/1.1\r\nContent-Length: 5\r\n\r\n",
            "400",
        ),
        (
            "POST /v1/chains/00/records HTTP/1.1\r\nContent-Length: 999999999999\r\n\r\n",
            "413",
        ),
        ("POST /v1/chains/00/records HTTP/1.1\r\n\r\n", "400"),
        (
            "POST /v1/chains/00/records HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n",
            "400",
        ),
        (
            "POST /v1/chains/00/records HTTP/1.1\r\nContent-Length: 1\r\nContent-Length: 2\r\n\r\n",
            "400",
        ),
    ] {
        let (response, took) = exchange(addr, head.as_bytes());
        assert_eq!(status(&response), expected, "{head:?}: {response}");
        assert!(took < DEADLINE, "{head:?} waited {took:?}");
    }
}

#[test]
fn malformed_and_oversized_heads_are_bad_requests() {
    let addr = server();
    for bytes in [
        b"BREW /v1/health HTCPCP/1.0\r\n\r\n".to_vec(),
        b"GET v1/health HTTP/1.1\r\n\r\n".to_vec(),
        b"GET /v1/health HTTP/1.1\r\nno colon\r\n\r\n".to_vec(),
        [
            b"GET /v1/health HTTP/1.1\r\nX: ".as_slice(),
            &vec![b'a'; 20_000],
            b"\r\n\r\n",
        ]
        .concat(),
    ] {
        let (response, _) = exchange(addr, &bytes);
        assert_eq!(status(&response), "400", "{response}");
    }
}

/// The web app calls the server from another origin, so a browser asks first (`OPTIONS`) and shows
/// the app only answers that allow it, errors included.
#[test]
fn a_browser_may_call_from_another_origin() {
    let addr = server();
    let (preflight, _) = exchange(
        addr,
        b"OPTIONS /v1/chains/00/records HTTP/1.1\r\nOrigin: https://app.example\r\nAccess-Control-Request-Method: POST\r\nAccess-Control-Request-Headers: authorization,content-type\r\n\r\n",
    );
    assert_eq!(status(&preflight), "204", "{preflight}");
    for header in [
        "Access-Control-Allow-Origin: *\r\n",
        "Access-Control-Allow-Methods: GET, POST, DELETE\r\n",
        "Access-Control-Allow-Headers: Authorization, Content-Type\r\n",
    ] {
        assert!(preflight.contains(header), "{header:?}: {preflight}");
    }
    for request in [
        "GET /v1/health HTTP/1.1\r\n\r\n",
        "GET /v1/nothing HTTP/1.1\r\n\r\n",
        "nonsense\r\n\r\n",
    ] {
        let (response, _) = exchange(addr, request.as_bytes());
        assert!(
            response.contains("\r\nAccess-Control-Allow-Origin: *\r\n"),
            "{request:?}: {response}"
        );
    }
}
