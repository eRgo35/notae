//! The HTTP loop: `tiny_http` on a few threads around one locked [`Store`].

use std::io::Read;
use std::sync::{Arc, Mutex, PoisonError};
use std::thread;

use tiny_http::{Header, Server};

use crate::{Request, Store, handle};

/// Answers requests on `server` with `threads` threads (at least one) until the server is
/// unblocked or fails. Blocks the calling thread, which is one of the workers.
pub fn serve(server: Server, store: Store, threads: usize) {
    let server = Arc::new(server);
    let store = Arc::new(Mutex::new(store));
    let workers: Vec<_> = (1..threads.max(1))
        .map(|_| {
            let (server, store) = (Arc::clone(&server), Arc::clone(&store));
            thread::spawn(move || work(&server, &store))
        })
        .collect();
    work(&server, &store);
    for worker in workers {
        let _ = worker.join();
    }
}

fn work(server: &Server, store: &Mutex<Store>) {
    while let Ok(mut incoming) = server.recv() {
        let limit = store
            .lock()
            .unwrap_or_else(PoisonError::into_inner)
            .limits
            .body;
        // One byte past the limit is enough for `handle` to answer 413.
        let mut body = Vec::new();
        let read = incoming
            .as_reader()
            .take(u64::try_from(limit).unwrap_or(u64::MAX).saturating_add(1))
            .read_to_end(&mut body);
        let request = Request {
            method: incoming.method().as_str().to_owned(),
            url: incoming.url().to_owned(),
            authorization: incoming
                .headers()
                .iter()
                .find(|h| h.field.equiv("Authorization"))
                .map(|h| h.value.as_str().to_owned()),
            body,
        };
        let response = match read {
            Ok(_) => handle(
                &mut store.lock().unwrap_or_else(PoisonError::into_inner),
                &request,
            ),
            Err(_) => crate::Response {
                status: 400,
                body: br#"{"error":"bad_request"}"#.to_vec(),
            },
        };
        let mut reply =
            tiny_http::Response::from_data(response.body).with_status_code(response.status);
        if response.status != 204
            && let Ok(header) = Header::from_bytes("Content-Type", "application/json")
        {
            reply.add_header(header);
        }
        // A client that went away is not the server's problem.
        let _ = incoming.respond(reply);
    }
}
