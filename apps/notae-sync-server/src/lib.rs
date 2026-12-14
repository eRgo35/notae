//! The Notae sync server prototype.
//!
//! It stores opaque, versioned records per sync chain and never sees plaintext: see
//! `docs/superpowers/specs/2026-12-13-sync-server-prototype-design.md` and `docs/sync-server.md`.
//! [`handle`] does all the work on a plain [`Request`], so it is tested without a socket;
//! [`serve`] runs it over `std::net`.

mod http;
mod store;

use notae_sync::hex;
use notae_sync::wire::{
    ErrorBody, Health, PullResponse, PulledRecord, PushRequest, PushResponse, PushResult,
};
use sha2::{Digest, Sha256};

pub use http::serve;
pub use store::{Limits, Store};
use store::{StoreError, Write, Written};

/// An HTTP request, as [`handle`] needs it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Request {
    /// `GET`, `POST`, `DELETE`…
    pub method: String,
    /// The path and query, as in the request line.
    pub url: String,
    /// The `Authorization` header, if any.
    pub authorization: Option<String>,
    /// The body (the HTTP layer reads at most one byte past the body limit).
    pub body: Vec<u8>,
}

/// An HTTP response: a status and a JSON body (empty for `204`).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Response {
    /// The status code.
    pub status: u16,
    /// The JSON body.
    pub body: Vec<u8>,
}

/// Why a request failed; each is one status and one `{"error": …}` code.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Fail {
    BadRequest,
    Unauthorized,
    NotFound,
    /// The chain was deleted; it is never recreated.
    Gone,
    TooLarge,
    Internal,
}

impl Fail {
    fn response(self) -> Response {
        let (status, code) = match self {
            Fail::BadRequest => (400, "bad_request"),
            Fail::Unauthorized => (401, "unauthorized"),
            Fail::NotFound => (404, "not_found"),
            Fail::Gone => (410, "deleted"),
            Fail::TooLarge => (413, "too_large"),
            Fail::Internal => (500, "internal"),
        };
        json(
            status,
            &ErrorBody {
                error: code.to_owned(),
            },
        )
    }
}

impl From<rusqlite::Error> for Fail {
    fn from(e: rusqlite::Error) -> Self {
        eprintln!("storage error: {e}");
        Fail::Internal
    }
}

impl From<StoreError> for Fail {
    fn from(e: StoreError) -> Self {
        match e {
            StoreError::Unauthorized => Fail::Unauthorized,
            StoreError::TooLarge => Fail::TooLarge,
            StoreError::Sql(e) => e.into(),
        }
    }
}

/// Answers one request of the `/v1` API.
pub fn handle(store: &mut Store, request: &Request) -> Response {
    route(store, request).unwrap_or_else(Fail::response)
}

fn route(store: &mut Store, request: &Request) -> Result<Response, Fail> {
    let (path, query) = request.url.split_once('?').unwrap_or((&request.url, ""));
    let segments: Vec<&str> = path.split('/').collect();
    match (request.method.as_str(), segments.as_slice()) {
        ("GET", ["", "v1", "health"]) => Ok(json(200, &Health { ok: true })),
        ("GET", ["", "v1", "chains", chain, "records"]) => pull(store, request, chain, query),
        ("POST", ["", "v1", "chains", chain, "records"]) => push(store, request, chain),
        ("DELETE", ["", "v1", "chains", chain]) => delete(store, request, chain),
        _ => Err(Fail::NotFound),
    }
}

fn pull(store: &mut Store, request: &Request, chain: &str, query: &str) -> Result<Response, Fail> {
    let chain = key(chain).ok_or(Fail::BadRequest)?;
    refuse_deleted(store, &chain)?;
    let mut since: u64 = 0;
    let mut limit = store.limits.pull;
    for pair in query.split('&').filter(|pair| !pair.is_empty()) {
        match pair.split_once('=') {
            Some(("since", value)) => since = value.parse().map_err(|_| Fail::BadRequest)?,
            Some(("limit", value)) => limit = value.parse().map_err(|_| Fail::BadRequest)?,
            _ => {}
        }
    }
    let limit = limit.clamp(1, store.limits.pull);
    authorize(store, request, &chain)?;
    let (records, more) = store.pull(
        &chain,
        i64::try_from(since).map_err(|_| Fail::BadRequest)?,
        limit,
    )?;
    let cursor = records
        .last()
        .map_or(Ok(since), |last| u64::try_from(last.version))
        .map_err(|_| Fail::Internal)?;
    let records = records
        .into_iter()
        .map(|r| {
            Ok(PulledRecord {
                id: hex::encode(&r.id),
                version: version(r.version)?,
                blob: hex::encode(&r.blob),
            })
        })
        .collect::<Result<Vec<_>, Fail>>()?;
    Ok(json(
        200,
        &PullResponse {
            records,
            cursor,
            more,
        },
    ))
}

fn push(store: &mut Store, request: &Request, chain: &str) -> Result<Response, Fail> {
    let chain = key(chain).ok_or(Fail::BadRequest)?;
    refuse_deleted(store, &chain)?;
    let auth_hash = token_hash(request)?;
    if request.body.len() > store.limits.body {
        return Err(Fail::TooLarge);
    }
    let body: PushRequest = serde_json::from_slice(&request.body).map_err(|_| Fail::BadRequest)?;
    if body.records.len() > store.limits.push {
        return Err(Fail::TooLarge);
    }
    let mut writes = Vec::with_capacity(body.records.len());
    let mut ids = std::collections::HashSet::new();
    for record in &body.records {
        let id = key(&record.id).ok_or(Fail::BadRequest)?;
        // One write per record: a repeated id would only repeat its conflict.
        if !ids.insert(id) {
            return Err(Fail::BadRequest);
        }
        let blob = hex::decode(&record.blob).map_err(|_| Fail::BadRequest)?;
        if blob.len() > store.limits.blob {
            return Err(Fail::TooLarge);
        }
        // A base past SQLite's integers is never a record's version: a conflict, as any stale base.
        let base = i64::try_from(record.base).unwrap_or(-1);
        writes.push(Write {
            id: id.to_vec(),
            base,
            blob,
        });
    }
    let results = store
        .push(&chain, &auth_hash, &writes)?
        .into_iter()
        .map(|written| match written {
            Written::Ok { id, version: v } => Ok(PushResult::Ok {
                id: hex::encode(&id),
                version: version(v)?,
            }),
            Written::Conflict {
                id,
                version: v,
                blob,
            } => Ok(PushResult::Conflict {
                id: hex::encode(&id),
                version: version(v)?,
                blob: blob.map(|blob| hex::encode(&blob)),
            }),
        })
        .collect::<Result<Vec<_>, Fail>>()?;
    Ok(json(200, &PushResponse { results }))
}

fn delete(store: &mut Store, request: &Request, chain: &str) -> Result<Response, Fail> {
    let chain = key(chain).ok_or(Fail::BadRequest)?;
    refuse_deleted(store, &chain)?;
    authorize(store, request, &chain)?;
    store.delete(&chain)?;
    Ok(Response {
        status: 204,
        body: Vec::new(),
    })
}

/// `410` for a deleted chain, before any token check: there is no data left to protect.
fn refuse_deleted(store: &Store, chain: &[u8]) -> Result<(), Fail> {
    if store.is_deleted(chain)? {
        Err(Fail::Gone)
    } else {
        Ok(())
    }
}

/// Checks the bearer token of a request on an existing chain: `404` for an unknown chain, `401`
/// for a missing or wrong token.
fn authorize(store: &Store, request: &Request, chain: &[u8]) -> Result<(), Fail> {
    let hash = token_hash(request)?;
    match store.auth_hash(chain)? {
        None => Err(Fail::NotFound),
        Some(stored) if stored == hash => Ok(()),
        Some(_) => Err(Fail::Unauthorized),
    }
}

/// The SHA-256 of the 32-byte token in `Authorization: Bearer <64 hex>`.
fn token_hash(request: &Request) -> Result<Vec<u8>, Fail> {
    let token = request
        .authorization
        .as_deref()
        .and_then(|header| header.strip_prefix("Bearer "))
        .and_then(key)
        .ok_or(Fail::Unauthorized)?;
    Ok(Sha256::digest(token).to_vec())
}

/// A 32-byte value from 64 lowercase hex (a chain id, record id or token).
fn key(text: &str) -> Option<[u8; 32]> {
    hex::decode(text).ok()?.try_into().ok()
}

fn version(v: i64) -> Result<u64, Fail> {
    u64::try_from(v).map_err(|_| Fail::Internal)
}

fn json<T: serde::Serialize>(status: u16, body: &T) -> Response {
    match serde_json::to_vec(body) {
        Ok(body) => Response { status, body },
        // The wire types always serialize; this keeps the panic policy.
        Err(_) => Response {
            status: 500,
            body: br#"{"error":"internal"}"#.to_vec(),
        },
    }
}
