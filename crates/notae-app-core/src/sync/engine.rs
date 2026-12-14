//! The sync round as a request/response state machine: the core decides every request and reads
//! every answer, the host only does the HTTP. No I/O here but `sync-state.json` through
//! [`DataFiles`].
//!
//! A round: [Create: push the settings record] → pull pages until `more: false` (the cursor and
//! the seen records are saved after each page) → push changed records and the user's deletions in
//! batches → on a conflict, merge the server's copy and retry from its version (at most
//! [`MAX_RETRIES`] times per record), or pull again when the conflict carries no blob → save.
//!
//! The host's loop: [`SyncEngine::next_request`] → send it → [`SyncEngine::handle_response`] (or
//! [`SyncEngine::transport_failed`]) → repeat until `next_request` is `None`.
//!
//! **Saving the stores first.** When an answer changed the stores it returns one
//! [`SyncOutcome::Saved`], and the engine keeps the cursor and the seen records of that step in
//! memory only: `next_request` is `None` until the host has written the stores and called
//! [`SyncEngine::stores_saved`], and answers handed in meanwhile are ignored. With `true` the
//! engine writes `sync-state.json` and the round goes on (a finished Create or Join round only now
//! turns sync on and returns [`SyncOutcome::StoreSecret`]); with `false` it forgets the step, ends
//! the round with [`SyncError::Storage`] (a Create or Join turns sync back off) and the next round
//! pulls the same records again. If the app dies in between, the old cursor is what
//! `sync-state.json` still holds, so nothing pulled is lost.
//!
//! A foreground round counts for the [`FOREGROUND_INTERVAL_MS`] throttle when it starts, so a
//! failed one still holds back the next foreground round (not a manual one). A Join that fails
//! after a page was merged turns sync back off but leaves the merged chain data in the stores.

use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::sync::Arc;

use notae_sync::wire::{PullResponse, PushRecord, PushRequest, PushResponse, PushResult};
use notae_sync::{ChainKeys, Envelope, Kind, SyncCode, hex};
use serde::Serialize;

use crate::data_files::DataFiles;

use super::check_address;
use super::qr::{QrMatrix, qr_encode};
use super::records::{Changed, LocalRecord, SyncStores, data_hash};
use super::state::{Seen, SyncKinds, SyncState, Tombstone};

/// A foreground round runs at most once in this long.
pub const FOREGROUND_INTERVAL_MS: i64 = 180_000;
/// Records per pull page.
const PAGE_LIMIT: u32 = 500;
/// Writes per push.
const BATCH_RECORDS: usize = 100;
/// Hex blob text per push.
const BATCH_HEX: usize = 4 << 20;
/// The largest sealed record the server takes.
const MAX_BLOB: usize = 1 << 20;
/// Conflict retries per record per round.
const MAX_RETRIES: u32 = 3;

/// Where sync stands on this device.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, uniffi::Enum)]
pub enum SyncPhase {
    /// No chain: Notae makes no sync request.
    Off,
    /// The first round of a new chain.
    Creating,
    /// The first round on a chain another device made.
    Joining,
    /// Syncing.
    On,
    /// Deleting the chain on the server.
    Deleting,
}

/// Why a round starts.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, uniffi::Enum)]
pub enum SyncTrigger {
    /// The app came to the foreground (at most once per [`FOREGROUND_INTERVAL_MS`]).
    Foreground,
    /// Synced data changed here.
    LocalChange,
    /// The user asked.
    Manual,
}

/// What went wrong with sync.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, uniffi::Enum)]
#[serde(tag = "type")]
pub enum SyncError {
    /// The server address is not `https://` (or plain `http://` to a local host).
    BadAddress,
    /// The sync code does not read.
    BadCode {
        /// What is wrong with it.
        detail: String,
    },
    /// The server has no data for this code.
    NoChain,
    /// The chain was deleted on the server.
    Deleted,
    /// The server refused the token.
    Unauthorized,
    /// The request did not get through.
    Offline {
        /// The host's message.
        detail: String,
    },
    /// Another HTTP status (a redirect included).
    Server {
        /// The status.
        status: u16,
    },
    /// An answer, or a record in it, that does not read.
    BadResponse,
    /// The host could not save the stores a step changed.
    Storage,
    /// Records too large to sync were left out.
    TooLarge {
        /// How many.
        records: u32,
    },
}

/// The sync status for the screen.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, uniffi::Record)]
pub struct SyncInfo {
    /// Where sync stands.
    pub phase: SyncPhase,
    /// The server address, when not off.
    pub server: Option<String>,
    /// What syncs.
    pub kinds: SyncKinds,
    /// A round is in flight.
    pub running: bool,
    /// When the last round finished, in unix ms.
    pub last_success_ms: Option<i64>,
    /// What the last round ran into.
    pub last_error: Option<SyncError>,
}

/// A request for the host to send. No redirects may be followed.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, uniffi::Record)]
pub struct HttpRequest {
    /// `GET`, `POST` or `DELETE`.
    pub method: String,
    /// The whole URL.
    pub url: String,
    /// For `Authorization: Bearer <token>`.
    pub bearer: String,
    /// A JSON body.
    pub body: Option<String>,
}

/// The server's answer.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, uniffi::Record)]
pub struct HttpResponse {
    /// The HTTP status.
    pub status: u16,
    /// The body as text.
    pub body: String,
}

/// What the host does after a step.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SyncOutcome {
    /// Keep the seed (a Create or Join round succeeded).
    StoreSecret {
        /// The server address.
        server: String,
        /// The 32-byte seed, hex.
        seed_hex: String,
    },
    /// Drop the seed (turned off, deleted, or gone from the server).
    ForgetSecret,
    /// A pulled settings record changed the language.
    ApplyLanguage {
        /// `""`, `en` or `pl`.
        tag: String,
    },
    /// Pulled records changed these stores: save and redraw them.
    Saved(Changed),
}

/// One write of a push, with what to remember when it is stored.
#[derive(Debug, Clone)]
struct Write {
    id: String,
    base: u64,
    blob: String,
    kind: Kind,
    key: String,
    /// The data hash, or empty for a tombstone.
    hash: String,
    tombstone: Option<i64>,
}

#[derive(Debug, Clone)]
enum Step {
    /// Create: the settings record, built on the first `next_request`.
    Create,
    Pull {
        since: u64,
    },
    Push {
        writes: Vec<Write>,
        create: bool,
    },
    Delete,
}

#[derive(Debug)]
struct Round {
    step: Step,
    /// Conflicts per record id.
    retries: BTreeMap<String, u32>,
    /// Records left out as too large.
    too_large: BTreeSet<String>,
    /// A record of a page did not open.
    bad_record: bool,
    /// This round's pull started from 0 because a kind was turned on.
    repull: bool,
}

impl Round {
    fn new(step: Step) -> Self {
        Self {
            step,
            retries: BTreeMap::new(),
            too_large: BTreeSet::new(),
            bad_record: false,
            repull: false,
        }
    }
}

/// The chain this device is on.
#[derive(Debug)]
struct Chain {
    server: String,
    code: SyncCode,
    keys: ChainKeys,
}

/// The sync engine of one device.
#[derive(Debug)]
pub struct SyncEngine {
    files: Arc<dyn DataFiles>,
    phase: SyncPhase,
    chain: Option<Chain>,
    state: SyncState,
    last_error: Option<SyncError>,
    round: Option<Round>,
    /// The state as written before a step whose store changes the host has not confirmed.
    unsaved: Option<SyncState>,
}

fn chain_for(server: &str, code: SyncCode) -> Result<Chain, SyncError> {
    let server = check_address(server).ok_or(SyncError::BadAddress)?;
    let keys = ChainKeys::derive(&code);
    Ok(Chain { server, code, keys })
}

impl SyncEngine {
    /// The engine, off until [`Self::resume`], [`Self::create`] or [`Self::join`].
    #[must_use]
    pub fn load(files: Arc<dyn DataFiles>) -> Self {
        Self {
            files,
            phase: SyncPhase::Off,
            chain: None,
            state: SyncState::default(),
            last_error: None,
            round: None,
            unsaved: None,
        }
    }

    /// Starts a new chain on `server`; its first round (already begun) pushes the settings.
    ///
    /// # Errors
    ///
    /// [`SyncError::BadAddress`], or [`SyncError::BadCode`] when no random seed is available.
    pub fn create(&mut self, server: &str) -> Result<(), SyncError> {
        check_address(server).ok_or(SyncError::BadAddress)?;
        let code = SyncCode::generate().map_err(|e| SyncError::BadCode {
            detail: e.to_string(),
        })?;
        self.begin(chain_for(server, code)?, SyncPhase::Creating, Step::Create);
        Ok(())
    }

    /// Joins the chain of `words` on `server`; its first round (already begun) pulls. Nothing is
    /// sent until the host asks for [`Self::next_request`].
    ///
    /// # Errors
    ///
    /// [`SyncError::BadAddress`] or [`SyncError::BadCode`].
    pub fn join(&mut self, server: &str, words: &str) -> Result<(), SyncError> {
        check_address(server).ok_or(SyncError::BadAddress)?;
        let code = SyncCode::parse(words).map_err(|e| SyncError::BadCode {
            detail: e.to_string(),
        })?;
        self.begin(
            chain_for(server, code)?,
            SyncPhase::Joining,
            Step::Pull { since: 0 },
        );
        Ok(())
    }

    /// Turns sync on with the secret the host kept, and the saved state of that chain.
    ///
    /// # Errors
    ///
    /// [`SyncError::BadAddress`] or [`SyncError::BadCode`].
    pub fn resume(&mut self, server: &str, seed_hex: &str) -> Result<(), SyncError> {
        check_address(server).ok_or(SyncError::BadAddress)?;
        let bad = |detail: &str| SyncError::BadCode {
            detail: detail.to_owned(),
        };
        let seed: [u8; 32] = hex::decode(seed_hex)
            .map_err(|e| bad(&e.to_string()))?
            .try_into()
            .map_err(|_| bad("a seed has 32 bytes"))?;
        let chain = chain_for(server, SyncCode::from_seed(seed))?;
        let chain_id = chain.keys.chain_id();
        self.state = match SyncState::load(self.files.as_ref()) {
            Some(state) if state.chain == chain_id => state,
            _ => SyncState {
                chain: chain_id,
                kinds: self.state.kinds,
                ..SyncState::default()
            },
        };
        self.chain = Some(chain);
        self.phase = SyncPhase::On;
        self.round = None;
        self.unsaved = None;
        Ok(())
    }

    fn begin(&mut self, chain: Chain, phase: SyncPhase, step: Step) {
        self.state = SyncState {
            chain: chain.keys.chain_id(),
            kinds: self.state.kinds,
            ..SyncState::default()
        };
        self.chain = Some(chain);
        self.phase = phase;
        self.last_error = None;
        self.round = Some(Round::new(step));
        self.unsaved = None;
    }

    /// Starts a round. False when off, when a round runs, or for a foreground round within
    /// [`FOREGROUND_INTERVAL_MS`] of the last one.
    pub fn start_round(&mut self, trigger: SyncTrigger, now_ms: i64) -> bool {
        if self.phase != SyncPhase::On || self.running() {
            return false;
        }
        if trigger == SyncTrigger::Foreground {
            if self
                .state
                .last_foreground_ms
                .is_some_and(|last| now_ms - last < FOREGROUND_INTERVAL_MS)
            {
                return false;
            }
            self.state.last_foreground_ms = Some(now_ms);
            self.save();
        }
        let repull = self.state.repull;
        let since = if repull { 0 } else { self.state.cursor };
        let mut round = Round::new(Step::Pull { since });
        round.repull = repull;
        self.round = Some(round);
        true
    }

    fn running(&self) -> bool {
        self.round.is_some() || self.unsaved.is_some()
    }

    /// The next request of the round, or `None` when no round runs.
    pub fn next_request(&mut self, stores: &SyncStores) -> Option<HttpRequest> {
        if self.unsaved.is_some() {
            return None;
        }
        let chain = self.chain.as_ref()?;
        let round = self.round.as_mut()?;
        if matches!(round.step, Step::Create) {
            let settings = stores
                .local_records(&SyncKinds::default())
                .into_iter()
                .find(|record| record.kind == Kind::Settings)?;
            let writes = seal(&chain.keys, &self.state, &settings, round)
                .into_iter()
                .collect();
            round.step = Step::Push {
                writes,
                create: true,
            };
        }
        let records = format!(
            "{}/v1/chains/{}/records",
            chain.server,
            chain.keys.chain_id()
        );
        let (method, url, body) = match &round.step {
            Step::Create => return None,
            Step::Pull { since } => (
                "GET",
                format!("{records}?since={since}&limit={PAGE_LIMIT}"),
                None,
            ),
            Step::Push { writes, .. } => {
                let push = PushRequest {
                    records: writes
                        .iter()
                        .map(|write| PushRecord {
                            id: write.id.clone(),
                            base: write.base,
                            blob: write.blob.clone(),
                        })
                        .collect(),
                };
                ("POST", records, serde_json::to_string(&push).ok())
            }
            Step::Delete => (
                "DELETE",
                format!("{}/v1/chains/{}", chain.server, chain.keys.chain_id()),
                None,
            ),
        };
        Some(HttpRequest {
            method: method.to_owned(),
            url,
            bearer: chain.keys.auth_token(),
            body,
        })
    }

    /// Reads the answer to the last request.
    pub fn handle_response(
        &mut self,
        response: HttpResponse,
        stores: &mut SyncStores,
        now_ms: i64,
    ) -> Vec<SyncOutcome> {
        // No answer is due while the host saves the stores of the last one.
        if self.unsaved.is_some() {
            return Vec::new();
        }
        let Some(round) = self.round.take() else {
            return Vec::new();
        };
        if response.status == 410 {
            self.turn_off(Some(SyncError::Deleted));
            return vec![SyncOutcome::ForgetSecret];
        }
        if let Step::Delete = round.step {
            if (200..300).contains(&response.status) {
                self.turn_off(None);
                return vec![SyncOutcome::ForgetSecret];
            }
            self.fail(status_error(response.status));
            return Vec::new();
        }
        if !(200..300).contains(&response.status) {
            self.fail(status_error(response.status));
            return Vec::new();
        }
        let before = self.state.clone();
        let mut changed = Changed::default();
        let mut outcomes = Vec::new();
        let result = match round.step {
            Step::Pull { .. } => self.handle_pull(
                round,
                &response.body,
                stores,
                now_ms,
                &mut changed,
                &mut outcomes,
            ),
            Step::Push { .. } => self.handle_push(
                round,
                &response.body,
                stores,
                now_ms,
                &mut changed,
                &mut outcomes,
            ),
            Step::Create | Step::Delete => Err(SyncError::BadResponse),
        };
        if result.is_err() {
            self.state = before.clone();
        }
        match result {
            Ok(Some(round)) => self.round = Some(round),
            // A finished first round keeps the secret, once its stores are saved.
            Ok(None) if changed.is_empty() => outcomes.extend(self.first_round_done()),
            Ok(None) => {}
            Err(error) => self.fail(error),
        }
        if changed.is_empty() {
            self.save();
        } else {
            outcomes.push(SyncOutcome::Saved(changed));
            self.unsaved = Some(before);
        }
        outcomes
    }

    /// After a finished round: a first round turns sync on and hands the secret to the host.
    fn first_round_done(&mut self) -> Vec<SyncOutcome> {
        match &self.chain {
            Some(chain) if matches!(self.phase, SyncPhase::Creating | SyncPhase::Joining) => {
                self.phase = SyncPhase::On;
                vec![SyncOutcome::StoreSecret {
                    server: chain.server.clone(),
                    seed_hex: hex::encode(chain.code.seed()),
                }]
            }
            _ => Vec::new(),
        }
    }

    /// The host has written the stores of the last [`SyncOutcome::Saved`] (`ok`), or could not.
    pub fn stores_saved(&mut self, ok: bool) -> Vec<SyncOutcome> {
        let Some(before) = self.unsaved.take() else {
            return Vec::new();
        };
        if ok {
            let outcomes = if self.round.is_none() {
                self.first_round_done()
            } else {
                Vec::new()
            };
            self.save();
            return outcomes;
        }
        self.state = before;
        self.round = None;
        self.fail(SyncError::Storage);
        self.save();
        Vec::new()
    }

    fn handle_pull(
        &mut self,
        mut round: Round,
        body: &str,
        stores: &mut SyncStores,
        now_ms: i64,
        changed: &mut Changed,
        outcomes: &mut Vec<SyncOutcome>,
    ) -> Result<Option<Round>, SyncError> {
        let page: PullResponse = serde_json::from_str(body).map_err(|_| SyncError::BadResponse)?;
        let Step::Pull { since } = round.step else {
            return Err(SyncError::BadResponse);
        };
        if page.more && page.cursor <= since {
            // A page that does not move the cursor would be asked for forever.
            return Err(SyncError::BadResponse);
        }
        let Some(chain) = &self.chain else {
            return Err(SyncError::BadResponse);
        };
        let mut applied = Vec::new();
        for record in &page.records {
            let envelope = hex::decode(&record.blob)
                .and_then(|blob| chain.keys.open_envelope(&record.id, &blob));
            let envelope = match envelope {
                Ok(envelope) => envelope,
                Err(error) => {
                    eprintln!("notae: skipped a pulled sync record that does not open: {error}");
                    round.bad_record = true;
                    continue;
                }
            };
            if self
                .state
                .records
                .get(&record.id)
                .is_some_and(|seen| seen.base >= record.version)
            {
                // This device wrote it.
                continue;
            }
            let pulled = apply_pulled(
                &mut self.state,
                stores,
                &envelope,
                now_ms,
                changed,
                outcomes,
            );
            if pulled != Pulled::KindOff {
                see_version(&mut self.state, &record.id, record.version);
            }
            if pulled == Pulled::Taken {
                applied.push((record.id.clone(), envelope));
            }
        }
        record_seen(&mut self.state, stores, &applied);
        self.state.cursor = page.cursor;
        if page.more {
            round.step = Step::Pull { since: page.cursor };
            return Ok(Some(round));
        }
        // Only the pass that started from 0 clears it: a kind turned on meanwhile waits for the
        // next round.
        if round.repull {
            self.state.repull = false;
            round.repull = false;
        }
        Ok(self.next_push(round, stores, now_ms))
    }

    fn handle_push(
        &mut self,
        mut round: Round,
        body: &str,
        stores: &mut SyncStores,
        now_ms: i64,
        changed: &mut Changed,
        outcomes: &mut Vec<SyncOutcome>,
    ) -> Result<Option<Round>, SyncError> {
        let Step::Push { writes, create } = &round.step else {
            return Err(SyncError::BadResponse);
        };
        let (writes, create) = (writes.clone(), *create);
        let response: PushResponse =
            serde_json::from_str(body).map_err(|_| SyncError::BadResponse)?;
        // Check the whole answer before taking any of it.
        let matches = response.results.len() == writes.len()
            && writes.iter().zip(&response.results).all(|(write, result)| {
                let (PushResult::Ok { id, .. } | PushResult::Conflict { id, .. }) = result;
                *id == write.id
            });
        if !matches {
            return Err(SyncError::BadResponse);
        }
        let Some(chain) = &self.chain else {
            return Err(SyncError::BadResponse);
        };
        let mut applied = Vec::new();
        let mut pull_again = false;
        for (write, result) in writes.iter().zip(response.results) {
            match result {
                PushResult::Ok { id, version } => {
                    self.state.records.insert(
                        id,
                        Seen {
                            base: version,
                            hash: write.hash.clone(),
                        },
                    );
                    if let Some(modified) = write.tombstone {
                        self.state.tombstones.retain(|t| {
                            !(t.kind == write.kind && t.key == write.key && t.modified == modified)
                        });
                    }
                }
                PushResult::Conflict { id, version, blob } => {
                    *round.retries.entry(id.clone()).or_default() += 1;
                    if version == 0
                        && let Some(seen) = self.state.records.get_mut(&id)
                    {
                        seen.base = 0;
                    }
                    match blob {
                        Some(blob) => {
                            // Without a blob the pull that follows raises the base, so it does
                            // not skip the server's copy as this device's own.
                            see_version(&mut self.state, &id, version);
                            let envelope = hex::decode(&blob)
                                .and_then(|blob| chain.keys.open_envelope(&id, &blob));
                            match envelope {
                                Ok(envelope) => {
                                    let pulled = apply_pulled(
                                        &mut self.state,
                                        stores,
                                        &envelope,
                                        now_ms,
                                        changed,
                                        outcomes,
                                    );
                                    if pulled == Pulled::Taken {
                                        applied.push((id, envelope));
                                    }
                                }
                                Err(error) => {
                                    eprintln!("notae: a sync conflict copy does not open: {error}");
                                    round.bad_record = true;
                                }
                            }
                        }
                        None if version > 0 => pull_again = true,
                        // The server has no such record: write it again from scratch.
                        None => {}
                    }
                }
            }
        }
        record_seen(&mut self.state, stores, &applied);
        if create || pull_again {
            let since = if create { 0 } else { self.state.cursor };
            round.step = Step::Pull { since };
            return Ok(Some(round));
        }
        Ok(self.next_push(round, stores, now_ms))
    }

    /// The next batch of the round, or the end of the round when nothing is left to push.
    fn next_push(&mut self, mut round: Round, stores: &SyncStores, now_ms: i64) -> Option<Round> {
        let writes = match &self.chain {
            Some(chain) => batch(&chain.keys, &mut self.state, stores, &mut round),
            None => Vec::new(),
        };
        if writes.is_empty() {
            self.finish(&round, now_ms);
            return None;
        }
        round.step = Step::Push {
            writes,
            create: false,
        };
        Some(round)
    }

    fn finish(&mut self, round: &Round, now_ms: i64) {
        self.state.last_success_ms = Some(now_ms);
        self.last_error = if round.too_large.is_empty() {
            round.bad_record.then_some(SyncError::BadResponse)
        } else {
            Some(SyncError::TooLarge {
                records: u32::try_from(round.too_large.len()).unwrap_or(u32::MAX),
            })
        };
    }

    /// The request could not be sent or answered.
    pub fn transport_failed(&mut self, detail: String) {
        if self.round.take().is_some() {
            self.fail(SyncError::Offline { detail });
        }
    }

    /// Ends the round with `error`; a first round turns sync back off.
    fn fail(&mut self, error: SyncError) {
        self.round = None;
        match self.phase {
            SyncPhase::Creating | SyncPhase::Joining => self.turn_off(Some(error)),
            SyncPhase::Deleting => {
                self.phase = SyncPhase::On;
                self.last_error = Some(error);
            }
            SyncPhase::On | SyncPhase::Off => self.last_error = Some(error),
        }
    }

    fn turn_off(&mut self, error: Option<SyncError>) {
        SyncState::remove(self.files.as_ref());
        self.state = SyncState {
            kinds: self.state.kinds,
            ..SyncState::default()
        };
        self.phase = SyncPhase::Off;
        self.chain = None;
        self.round = None;
        self.unsaved = None;
        self.last_error = error;
    }

    /// Writes the state, or while the host has not saved the stores of the last step, the state
    /// from before that step.
    fn save(&self) {
        if self.phase == SyncPhase::Off {
            return;
        }
        let state = self.unsaved.as_ref().unwrap_or(&self.state);
        if let Err(error) = state.save(self.files.as_ref()) {
            eprintln!("notae: cannot save the sync state: {error}");
        }
    }

    /// The sync code's 24 words, when on.
    #[must_use]
    pub fn words(&self) -> Option<String> {
        self.chain.as_ref().map(|chain| chain.code.words())
    }

    /// The QR code with the server address and the sync code, when on.
    #[must_use]
    pub fn qr(&self) -> Option<QrMatrix> {
        let chain = self.chain.as_ref()?;
        qr_encode(&chain.server, chain.code.seed())
    }

    /// Chooses what syncs; a kind turned on is pulled again from the start.
    pub fn set_kinds(&mut self, kinds: SyncKinds) {
        let old = self.state.kinds;
        let all = [
            Kind::Favorite,
            Kind::Set,
            Kind::ScoreNote,
            Kind::Drawing,
            Kind::Recent,
            Kind::Settings,
        ];
        let repull = all.iter().any(|&k| !old.allows(k) && kinds.allows(k));
        for state in std::iter::once(&mut self.state).chain(self.unsaved.as_mut()) {
            state.repull |= repull;
            state.kinds = kinds;
        }
        self.save();
    }

    /// Turns sync off on this device; its data stays.
    pub fn leave(&mut self) -> Vec<SyncOutcome> {
        self.turn_off(None);
        vec![SyncOutcome::ForgetSecret]
    }

    /// Starts a round that deletes the chain on the server. False when not on or a round runs.
    pub fn delete_chain(&mut self) -> bool {
        if self.phase != SyncPhase::On || self.running() {
            return false;
        }
        self.phase = SyncPhase::Deleting;
        self.round = Some(Round::new(Step::Delete));
        true
    }

    /// The status.
    #[must_use]
    pub fn info(&self) -> SyncInfo {
        SyncInfo {
            phase: self.phase,
            server: self.chain.as_ref().map(|chain| chain.server.clone()),
            kinds: self.state.kinds,
            running: self.running(),
            last_success_ms: self.state.last_success_ms,
            last_error: self.last_error.clone(),
        }
    }

    /// Notes a deletion the user made, to push as a tombstone. Nothing while off.
    pub fn record_deletion(&mut self, kind: Kind, key: &str, now_ms: i64) {
        if self.phase == SyncPhase::Off {
            return;
        }
        for state in std::iter::once(&mut self.state).chain(self.unsaved.as_mut()) {
            add_tombstone(state, kind, key, now_ms);
        }
        self.save();
    }
}

fn status_error(status: u16) -> SyncError {
    match status {
        401 => SyncError::Unauthorized,
        404 => SyncError::NoChain,
        status => SyncError::Server { status },
    }
}

fn add_tombstone(state: &mut SyncState, kind: Kind, key: &str, modified: i64) {
    state
        .tombstones
        .retain(|t| !(t.kind == kind && t.key == key));
    state.tombstones.push(Tombstone {
        kind,
        key: key.to_owned(),
        modified,
    });
}

/// What became of a pulled record.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Pulled {
    /// Its kind does not sync here: not looked at, so a later re-pull brings it.
    KindOff,
    /// A newer deletion here waits to be pushed against it.
    Kept,
    /// Merged into the stores.
    Taken,
}

/// The device has seen `version` of record `id`.
fn see_version(state: &mut SyncState, id: &str, version: u64) {
    let seen = state.records.entry(id.to_owned()).or_insert(Seen {
        base: 0,
        hash: String::new(),
    });
    seen.base = seen.base.max(version);
}

/// Applies a pulled envelope unless its kind is off or a newer local deletion waits. A pending
/// deletion that is not newer gives way (a tie goes to the server).
fn apply_pulled(
    state: &mut SyncState,
    stores: &mut SyncStores,
    envelope: &Envelope,
    now_ms: i64,
    changed: &mut Changed,
    outcomes: &mut Vec<SyncOutcome>,
) -> Pulled {
    if !state.kinds.allows(envelope.kind) {
        return Pulled::KindOff;
    }
    let pending = state
        .tombstones
        .iter()
        .position(|t| t.kind == envelope.kind && t.key == envelope.key);
    if let Some(index) = pending {
        if state.tombstones[index].modified > envelope.modified {
            return Pulled::Kept;
        }
        state.tombstones.remove(index);
    }
    let applied = stores.apply(envelope);
    *changed |= applied.changed;
    if let Some(tag) = applied.language {
        outcomes.push(SyncOutcome::ApplyLanguage { tag });
    }
    for key in applied.trimmed {
        add_tombstone(state, Kind::Recent, &key, now_ms);
    }
    Pulled::Taken
}

/// Remembers the hash of each taken record's local copy as the store now renders it (it may
/// have normalised the data), so it is not pushed back. A local copy that stayed newer than the
/// pulled one, or that is gone, gets no hash: the former is pushed, the latter has nothing to push.
fn record_seen(state: &mut SyncState, stores: &SyncStores, taken: &[(String, Envelope)]) {
    if taken.is_empty() {
        return;
    }
    let local: HashMap<(Kind, String), LocalRecord> = stores
        .local_records(&state.kinds)
        .into_iter()
        .map(|record| ((record.kind, record.key.clone()), record))
        .collect();
    for (id, envelope) in taken {
        let hash = local
            .get(&(envelope.kind, envelope.key.clone()))
            .filter(|record| record.modified == envelope.modified)
            .map(|record| data_hash(&record.data))
            .unwrap_or_default();
        if let Some(seen) = state.records.get_mut(id) {
            seen.hash = hash;
        }
    }
}

/// Seals one local record for a push; `None` (and counted) when it is too large.
fn seal(
    keys: &ChainKeys,
    state: &SyncState,
    record: &LocalRecord,
    round: &mut Round,
) -> Option<Write> {
    let envelope = Envelope::new(
        record.kind,
        &record.key,
        record.modified,
        record.data.clone(),
    );
    let (id, blob) = keys.seal_envelope(&envelope).ok()?;
    if blob.len() > MAX_BLOB {
        round.too_large.insert(id);
        return None;
    }
    Some(Write {
        base: state.records.get(&id).map_or(0, |seen| seen.base),
        id,
        blob: hex::encode(&blob),
        kind: record.kind,
        key: record.key.clone(),
        hash: data_hash(&record.data),
        tombstone: None,
    })
}

/// The next push: local records whose data changed since last seen, and pending deletions of
/// kinds that sync, at most [`BATCH_RECORDS`] and [`BATCH_HEX`] of blobs.
fn batch(
    keys: &ChainKeys,
    state: &mut SyncState,
    stores: &SyncStores,
    round: &mut Round,
) -> Vec<Write> {
    let local = stores.local_records(&state.kinds);
    // An item that exists again supersedes its deletion.
    state.tombstones.retain(|t| {
        !local
            .iter()
            .any(|record| record.kind == t.kind && record.key == t.key)
    });
    let skip = |round: &Round, id: &str| {
        round.too_large.contains(id) || round.retries.get(id).is_some_and(|&n| n > MAX_RETRIES)
    };
    let mut writes: Vec<Write> = Vec::new();
    let mut hex_len = 0;
    let mut add = |write: Write, writes: &mut Vec<Write>| {
        if writes.len() >= BATCH_RECORDS
            || (!writes.is_empty() && hex_len + write.blob.len() > BATCH_HEX)
        {
            return false;
        }
        hex_len += write.blob.len();
        writes.push(write);
        true
    };
    for record in &local {
        let id = keys.record_id(record.kind.as_str(), &record.key);
        let hash = data_hash(&record.data);
        if skip(round, &id) || state.records.get(&id).is_some_and(|seen| seen.hash == hash) {
            continue;
        }
        if let Some(write) = seal(keys, state, record, round)
            && !add(write, &mut writes)
        {
            return writes;
        }
    }
    for tombstone in &state.tombstones {
        if !state.kinds.allows(tombstone.kind) {
            continue;
        }
        let envelope = Envelope::tombstone(tombstone.kind, &tombstone.key, tombstone.modified);
        let Ok((id, blob)) = keys.seal_envelope(&envelope) else {
            continue;
        };
        if skip(round, &id) {
            continue;
        }
        let write = Write {
            base: state.records.get(&id).map_or(0, |seen| seen.base),
            id,
            blob: hex::encode(&blob),
            kind: tombstone.kind,
            key: tombstone.key.clone(),
            hash: String::new(),
            tombstone: Some(tombstone.modified),
        };
        if !add(write, &mut writes) {
            break;
        }
    }
    writes
}
