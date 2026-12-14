//! The HTTP loop on `std::net`: one request per connection, a deadline on reading it, a few
//! worker threads around one locked [`Store`].
//!
//! Every connection gets read and write timeouts, and reading the head and body must finish
//! within the request deadline, so a slow client holds a worker for at most that long. A body is
//! refused before it is read when the method takes none (`GET`, `DELETE`), when `Content-Length`
//! is missing on a `POST` or over the limit, or when it is chunked.
//!
//! Any web page may call the server (CORS `*`), as curl may: it reaches no existing chain without
//! that chain's bearer token, which a browser never sends by itself, and creating one is open to all.

use std::io::{self, BufRead, BufReader, Read, Write};
use std::net::{Shutdown, TcpListener, TcpStream};
use std::sync::mpsc::{self, Receiver};
use std::sync::{Arc, Mutex, PoisonError};
use std::thread;
use std::time::{Duration, Instant};

use crate::{Request, Response, Store, handle};

/// The largest request line plus headers.
const MAX_HEAD: u64 = 16 << 10;

/// What every answer lets a page of another origin, the web app, send and read.
const CORS: &str = "Access-Control-Allow-Origin: *\r\n\
    Access-Control-Allow-Methods: GET, POST, DELETE\r\n\
    Access-Control-Allow-Headers: Authorization, Content-Type\r\n\
    Access-Control-Max-Age: 86400\r\n";

/// Answers requests on `listener` with `threads` workers (at least one); each request must arrive
/// whole within `deadline`. Blocks the calling thread, which accepts connections, until the
/// listener fails.
pub fn serve(listener: TcpListener, store: Store, threads: usize, deadline: Duration) {
    let store = Arc::new(Mutex::new(store));
    let (sender, receiver) = mpsc::sync_channel::<TcpStream>(threads.max(1) * 16);
    let receiver = Arc::new(Mutex::new(receiver));
    for _ in 0..threads.max(1) {
        let (store, receiver) = (Arc::clone(&store), Arc::clone(&receiver));
        thread::spawn(move || work(&receiver, &store, deadline));
    }
    for stream in listener.incoming() {
        match stream {
            Ok(stream) => {
                if sender.send(stream).is_err() {
                    break;
                }
            }
            Err(e) => eprintln!("accept: {e}"),
        }
    }
}

fn work(receiver: &Mutex<Receiver<TcpStream>>, store: &Mutex<Store>, deadline: Duration) {
    loop {
        let next = receiver
            .lock()
            .unwrap_or_else(PoisonError::into_inner)
            .recv();
        let Ok(stream) = next else { return };
        connection(stream, store, deadline);
    }
}

fn connection(stream: TcpStream, store: &Mutex<Store>, deadline: Duration) {
    let body_limit = store
        .lock()
        .unwrap_or_else(PoisonError::into_inner)
        .limits
        .body;
    let response = match read_request(&stream, body_limit, deadline) {
        // A browser's CORS preflight; `write_response` adds what it allows.
        Ok(request) if request.method == "OPTIONS" => Response {
            status: 204,
            body: Vec::new(),
        },
        Ok(request) => handle(
            &mut store.lock().unwrap_or_else(PoisonError::into_inner),
            &request,
        ),
        Err(response) => response,
    };
    // A client that went away is not the server's problem.
    let _ = stream.set_write_timeout(Some(deadline));
    let _ = write_response(&stream, &response);
    let _ = stream.shutdown(Shutdown::Both);
}

/// Reads one request, or the error response to send instead.
fn read_request(
    stream: &TcpStream,
    body_limit: usize,
    deadline: Duration,
) -> Result<Request, Response> {
    let mut reader = BufReader::new(Deadline {
        stream,
        end: now() + deadline,
    });
    let mut head = (&mut reader).take(MAX_HEAD);
    let request_line = line(&mut head)?;
    let mut parts = request_line.split(' ');
    let (Some(method), Some(url), Some(version), None) =
        (parts.next(), parts.next(), parts.next(), parts.next())
    else {
        return Err(error(400, "bad_request"));
    };
    if !matches!(version, "HTTP/1.0" | "HTTP/1.1") || !url.starts_with('/') {
        return Err(error(400, "bad_request"));
    }
    let mut content_length: Option<usize> = None;
    let mut authorization = None;
    loop {
        let header = line(&mut head)?;
        if header.is_empty() {
            break;
        }
        let Some((name, value)) = header.split_once(':') else {
            return Err(error(400, "bad_request"));
        };
        let value = value.trim();
        if name.eq_ignore_ascii_case("content-length") {
            let length = value.parse().map_err(|_| error(400, "bad_request"))?;
            if content_length.is_some_and(|known| known != length) {
                return Err(error(400, "bad_request"));
            }
            content_length = Some(length);
        } else if name.eq_ignore_ascii_case("transfer-encoding") {
            return Err(error(400, "bad_request"));
        } else if name.eq_ignore_ascii_case("authorization") {
            authorization = Some(value.to_owned());
        }
    }
    let length = match (method, content_length) {
        ("POST", None) => return Err(error(400, "bad_request")),
        ("POST", Some(length)) if length > body_limit => return Err(error(413, "too_large")),
        (_, None | Some(0)) => 0,
        ("POST", Some(length)) => length,
        // GET and DELETE take no body.
        (_, Some(_)) => return Err(error(400, "bad_request")),
    };
    let mut body = vec![0; length];
    reader.read_exact(&mut body).map_err(|e| read_error(&e))?;
    Ok(Request {
        method: method.to_owned(),
        url: url.to_owned(),
        authorization,
        body,
    })
}

/// One line of the head without its line end; a head past [`MAX_HEAD`] is `400`.
fn line(head: &mut impl BufRead) -> Result<String, Response> {
    let mut bytes = Vec::new();
    head.read_until(b'\n', &mut bytes)
        .map_err(|e| read_error(&e))?;
    if bytes.last() != Some(&b'\n') {
        return Err(error(400, "bad_request"));
    }
    bytes.pop();
    if bytes.last() == Some(&b'\r') {
        bytes.pop();
    }
    String::from_utf8(bytes).map_err(|_| error(400, "bad_request"))
}

fn read_error(e: &io::Error) -> Response {
    match e.kind() {
        io::ErrorKind::TimedOut | io::ErrorKind::WouldBlock => error(408, "timeout"),
        _ => error(400, "bad_request"),
    }
}

fn error(status: u16, code: &str) -> Response {
    Response {
        status,
        body: format!(r#"{{"error":"{code}"}}"#).into_bytes(),
    }
}

fn write_response(mut stream: &TcpStream, response: &Response) -> io::Result<()> {
    let reason = match response.status {
        200 => "OK",
        204 => "No Content",
        400 => "Bad Request",
        401 => "Unauthorized",
        404 => "Not Found",
        408 => "Request Timeout",
        410 => "Gone",
        413 => "Content Too Large",
        _ => "Internal Server Error",
    };
    let mut head = format!(
        "HTTP/1.1 {} {reason}\r\nConnection: close\r\n{CORS}",
        response.status
    );
    if response.status != 204 {
        head.push_str(&format!(
            "Content-Type: application/json\r\nContent-Length: {}\r\n",
            response.body.len()
        ));
    }
    head.push_str("\r\n");
    stream.write_all(head.as_bytes())?;
    stream.write_all(&response.body)?;
    stream.flush()
}

/// A socket reader that times out at `end`, however slowly the bytes trickle in.
struct Deadline<'a> {
    stream: &'a TcpStream,
    end: Instant,
}

impl Read for Deadline<'_> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        let left = self.end.saturating_duration_since(now());
        if left.is_zero() {
            return Err(io::ErrorKind::TimedOut.into());
        }
        self.stream.set_read_timeout(Some(left))?;
        (&mut &*self.stream).read(buf)
    }
}

#[allow(clippy::disallowed_methods, reason = "the server never runs on wasm32")]
fn now() -> Instant {
    Instant::now()
}
