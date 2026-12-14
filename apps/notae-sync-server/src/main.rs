//! `notae-sync-server [--listen 127.0.0.1:8787] [--db sync.sqlite]`: the sync
//! server prototype. TLS ends in front of it (Traefik), so it listens on loopback by default.

use std::path::PathBuf;
use std::process::ExitCode;

use notae_sync_server::{Store, serve};

const USAGE: &str = "usage: notae-sync-server [--listen 127.0.0.1:8787] [--db sync.sqlite]";

fn main() -> ExitCode {
    let mut listen = String::from("127.0.0.1:8787");
    let mut db = PathBuf::from("sync.sqlite");
    let mut args = std::env::args().skip(1);
    while let Some(arg) = args.next() {
        match (arg.as_str(), args.next()) {
            ("--listen", Some(value)) => listen = value,
            ("--db", Some(value)) => db = PathBuf::from(value),
            _ => {
                eprintln!("{USAGE}");
                return ExitCode::from(2);
            }
        }
    }
    let store = match Store::open(&db) {
        Ok(store) => store,
        Err(e) => {
            eprintln!("cannot open {}: {e}", db.display());
            return ExitCode::FAILURE;
        }
    };
    let server = match tiny_http::Server::http(&listen) {
        Ok(server) => server,
        Err(e) => {
            eprintln!("cannot listen on {listen}: {e}");
            return ExitCode::FAILURE;
        }
    };
    println!(
        "notae-sync-server listening on http://{} with {}",
        server.server_addr(),
        db.display()
    );
    serve(server, store, 4);
    ExitCode::SUCCESS
}
