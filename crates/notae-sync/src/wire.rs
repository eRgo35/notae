//! The JSON bodies of the sync server's HTTP API (`/v1`). Binary values are lowercase hex.

use serde::{Deserialize, Serialize};

/// `GET /v1/health`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Health {
    /// Always `true`.
    pub ok: bool,
}

/// `GET /v1/chains/{chain}/records?since=&limit=`: the records with `version > since`, oldest
/// first.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PullResponse {
    /// At most `limit` records.
    pub records: Vec<PulledRecord>,
    /// The highest version returned, or `since` when nothing is new; the next `since`.
    pub cursor: u64,
    /// Whether more records follow this page.
    pub more: bool,
}

/// One record of a pull.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PulledRecord {
    /// The record id (64 hex).
    pub id: String,
    /// The chain's sequence number of the record's last write.
    pub version: u64,
    /// The sealed record (hex).
    pub blob: String,
}

/// `POST /v1/chains/{chain}/records`: at most 100 writes, each compared and set on its own.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PushRequest {
    /// The writes, applied in order.
    pub records: Vec<PushRecord>,
}

/// One write of a push.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PushRecord {
    /// The record id (64 hex).
    pub id: String,
    /// The version the device last saw; 0 for a record it never pulled.
    pub base: u64,
    /// The sealed record (hex).
    pub blob: String,
}

/// The answer to a [`PushRequest`], one result per write in the same order.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PushResponse {
    /// The results.
    pub results: Vec<PushResult>,
}

/// The result of one write.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "status", rename_all = "snake_case")]
pub enum PushResult {
    /// Stored as `version`.
    Ok {
        /// The record id.
        id: String,
        /// The record's new version.
        version: u64,
    },
    /// Not stored: the server's copy is not at `base`. Here is the server's copy: `version` 0 and
    /// no `blob` when the server has none; a `version` and no `blob` when the response already
    /// carries the most conflict blobs it may, so the device pulls the record.
    Conflict {
        /// The record id.
        id: String,
        /// The server's version of the record.
        version: u64,
        /// The server's blob (hex), if it is in this response.
        #[serde(default, skip_serializing_if = "Option::is_none")]
        blob: Option<String>,
    },
}

/// The body of every error response: `{"error": "<code>"}`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ErrorBody {
    /// `bad_request`, `unauthorized`, `not_found`, `too_large` or `internal`.
    pub error: String,
}

#[cfg(test)]
mod tests {
    use serde_json::json;

    use super::*;

    #[test]
    fn push_results_are_tagged_by_status() {
        let ok = PushResult::Ok {
            id: "aa".into(),
            version: 3,
        };
        assert_eq!(
            serde_json::to_value(&ok).unwrap(),
            json!({"id": "aa", "status": "ok", "version": 3})
        );
        let conflict = PushResult::Conflict {
            id: "aa".into(),
            version: 4,
            blob: Some("0102".into()),
        };
        assert_eq!(
            serde_json::to_value(&conflict).unwrap(),
            json!({"id": "aa", "status": "conflict", "version": 4, "blob": "0102"})
        );
        let pull_it = PushResult::Conflict {
            id: "aa".into(),
            version: 4,
            blob: None,
        };
        assert_eq!(
            serde_json::to_value(&pull_it).unwrap(),
            json!({"id": "aa", "status": "conflict", "version": 4})
        );
        let back: PushResponse = serde_json::from_value(
            json!({"results": [{"id": "aa", "status": "ok", "version": 3}]}),
        )
        .unwrap();
        assert_eq!(back.results, vec![ok]);
    }

    #[test]
    fn pull_and_push_bodies_have_the_designed_shape() {
        let pull = json!({"records": [{"id": "aa", "version": 1, "blob": "00"}], "cursor": 1, "more": false});
        let parsed: PullResponse = serde_json::from_value(pull.clone()).unwrap();
        assert_eq!(serde_json::to_value(&parsed).unwrap(), pull);
        let push = json!({"records": [{"id": "aa", "base": 0, "blob": "00"}]});
        let parsed: PushRequest = serde_json::from_value(push.clone()).unwrap();
        assert_eq!(serde_json::to_value(&parsed).unwrap(), push);
        assert_eq!(
            serde_json::to_value(Health { ok: true }).unwrap(),
            json!({"ok": true})
        );
        assert_eq!(
            serde_json::to_value(ErrorBody {
                error: "too_large".into()
            })
            .unwrap(),
            json!({"error": "too_large"})
        );
    }
}
