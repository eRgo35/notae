// The core's Worker: runs the wasm core over the OPFS SQLite pool and talks to the main thread
// through src/lib/protocol.ts. The core runs under Driver::Pump, so its background work happens
// only in pump(), which this Worker calls after every message and once a second, and again in the
// next task while the core has more to do.
import init, { install_storage, WebCore } from '../wasm/pkg/notae_web.js';
import type {
  Backfill,
  Outgoing,
  QrMatrix,
  QrPayload,
  Snapshot,
  SyncError,
} from '../lib/core/types';
import type { FromWorker, LinkStatus, ToWorker } from '../lib/protocol';
import { opfsDir, type Dir } from './dir';
import {
  folderSources,
  isGeneration,
  lacksLibraryData,
  patchLibrary,
  repairPatch,
  SIDECAR_FILE,
  staleGenerations,
  unpackSources,
  unpackZip,
  type Manifest,
} from './library';
import {
  checkLinkIncremental,
  DOWNLOAD_FILE,
  downloadLink,
  LinkError,
  linkFile,
  linkName,
  PATCH_DIR,
  shouldCheck,
  type Download,
  type LinkState,
} from './link';
import { deferFlushes, SnapshotFilter } from './quiet';
import { runRound, SyncScheduler, takeSyncEffect } from './sync';
import { forgetSecret, loadSecret, saveSecret } from './sync-secret';
import { ZipError } from './zip';

const STORAGE_RETRY_MS = 250;
const STORAGE_WAIT_MS = 5000;
const PUMP_INTERVAL_MS = 1000;

/** Where the saved link is kept; empty when there is none (the core can only write data files). */
const LINK_FILE = 'web/link.json';
/** The paths an update was applying when it stopped; empty when none. */
const PATCH_PENDING_FILE = 'web/patch-pending.json';
/** The content keys the main thread already tried to complete (back-fill), as a JSON array. */
const BACKFILL_TRIED_FILE = 'web/backfill-tried.json';

/** True while an import or an update changes the library; another import meanwhile is ignored. */
let importing = false;
/** The running check of the link, if any. */
let checking: Promise<void> | null = null;
/** Counts the links downloaded and forgotten: a check started before one of them drops its result. */
let linkEpoch = 0;
/** An update the link brought, waiting until no score is open. */
let waiting: Download | null = null;
/** The newest snapshot: an update waits while it has a viewer. */
let latest: Snapshot | null = null;
/**
 * A scan was asked for or seen running since the last back-fill list. A short scan can run without a busy banner ever
 * being posted, so asking counts too; the list goes out once the core is idle and the banner is not busy.
 */
let scanned = false;

/** SQLite's flushes, batched: an action's answer does not wait for the disk (#166). Set before the pool opens. */
const flushes =
  typeof FileSystemSyncAccessHandle === 'undefined'
    ? null
    : deferFlushes(FileSystemSyncAccessHandle.prototype);
/** The snapshots posted: one the page already has is not posted again. */
const snapshots = new SnapshotFilter();

function post(message: FromWorker): void {
  postMessage(message);
}

function fatal(error: unknown): void {
  post({ type: 'fatal', message: error instanceof Error ? error.message : String(error) });
}

/** Installs the OPFS pool, retrying while a tab that just lost the lock still holds its files. */
async function installStorage(): Promise<void> {
  const deadline = Date.now() + STORAGE_WAIT_MS;
  let toldBusy = false;
  for (;;) {
    try {
      await install_storage();
      return;
    } catch (error) {
      // Chromium and Firefox say the first, WebKit the second.
      const busy = /NoModificationAllowedError|InvalidStateError/.test(String(error));
      if (!busy || Date.now() >= deadline) throw error;
      if (!toldBusy) post({ type: 'storageBusy' });
      toldBusy = true;
      await new Promise((resolve) => setTimeout(resolve, STORAGE_RETRY_MS));
    }
  }
}

/**
 * Removes what a replaced or interrupted import or update left in the library folder: the generation folders that are
 * certainly not the library [keep] (staleGenerations: with no library on record the newest stays), a downloaded ZIP and
 * a patch. A [keep] that names no generation (a damaged manifest) removes nothing.
 */
async function removeLeftovers(keep: string | null): Promise<void> {
  if (keep !== null && !isGeneration(keep)) {
    console.warn('notae: the library names no generation folder; removing nothing:', keep);
    return;
  }
  const library = await opfsDir('notae-library');
  const names = await library.list('');
  const stale = new Set(staleGenerations(names, keep));
  for (const name of names) {
    if (stale.has(name) || name === DOWNLOAD_FILE || name === PATCH_DIR) await library.remove(name);
  }
}

/** The generation folder of the library the core has, null without one. */
function libraryDir(core: WebCore): string | null {
  const manifest = core.library_manifest();
  return manifest === undefined ? null : (JSON.parse(manifest) as { dir: string }).dir;
}

/** Removes the generation [dir]; when it cannot, the next start does. */
async function removeQuietly(library: Dir, dir: string): Promise<void> {
  try {
    await library.remove(dir);
  } catch (error) {
    console.warn('notae: cannot remove', dir, error);
  }
}

/** Imports the ZIP [file] unless an import is already running (that one goes on; this one is ignored). */
async function importZip(core: WebCore, file: File): Promise<void> {
  if (importing) {
    console.warn('notae: an import is already running; ignoring', file.name);
    return;
  }
  importing = true;
  try {
    post({ type: 'import', state: { kind: 'unpacking', name: file.name } });
    // The library no longer comes from the link.
    await forgetLink(core);
    await replaceLibrary(
      core,
      (library) => unpackZip(file, library),
      file.name.replace(/\.(zip|ntz)$/i, ''),
      [file.name],
    );
  } finally {
    importing = false;
  }
}

/** Imports the folder [folder] the user picked, as importZip does a ZIP. */
async function importFolder(core: WebCore, folder: FileSystemDirectoryHandle): Promise<void> {
  if (importing) {
    console.warn('notae: an import is already running; ignoring', folder.name);
    return;
  }
  importing = true;
  try {
    post({ type: 'import', state: { kind: 'unpacking', name: folder.name } });
    await forgetLink(core);
    await replaceLibrary(
      core,
      (library) => unpackSources(() => folderSources(folder), library),
      folder.name,
      [],
    );
  } finally {
    importing = false;
  }
}

/** Posts why an import failed. */
function importFailed(error: ZipError): void {
  post({
    type: 'import',
    state: {
      kind: 'failed',
      reason: error.reason,
      ...(error.detail === undefined ? {} : { detail: error.detail }),
    },
  });
}

/**
 * Unpacks the library with [unpack] (a ZIP or a folder) into a new generation, commits it by set_library and only then
 * removes the old generation. A failure keeps everything as it was. Returns the sidecar's bytes, null without one.
 */
async function commitLibrary(
  core: WebCore,
  unpack: (library: Dir) => Promise<{ manifest: Manifest; sidecar: Uint8Array | null }>,
  library: Dir,
): Promise<Uint8Array | null> {
  const previous = libraryDir(core);
  const { manifest, sidecar } = await unpack(library);
  try {
    core.set_library(JSON.stringify(manifest), sidecar);
  } catch (error) {
    await removeQuietly(library, manifest.dir);
    throw new ZipError('unreadable', String(error));
  }
  post({ type: 'library', dir: manifest.dir });
  if (previous !== null && isGeneration(previous)) await removeQuietly(library, previous);
  return sidecar;
}

/**
 * Makes the library that [unpack] produces the library named [name], posting the import's end, what the package lacks
 * or the failure; false when it failed. [files] are the names it came from (none for a folder).
 */
async function replaceLibrary(
  core: WebCore,
  unpack: (library: Dir) => Promise<{ manifest: Manifest; sidecar: Uint8Array | null }>,
  name: string,
  files: string[],
): Promise<boolean> {
  try {
    const sidecar = await commitLibrary(core, unpack, await opfsDir('notae-library'));
    core.library_root_picked(name);
    scanned = true;
    const state = lacksLibraryData(files, sidecar) ? ({ kind: 'noLibraryData' } as const) : null;
    post({ type: 'import', state });
    return true;
  } catch (error) {
    if (!(error instanceof ZipError)) throw error;
    importFailed(error);
    return false;
  }
}

/** The saved link, null when there is none. */
function savedLink(core: WebCore): LinkState | null {
  const bytes = core.read_data(LINK_FILE);
  if (bytes === undefined || bytes.length === 0) return null;
  return JSON.parse(new TextDecoder().decode(bytes)) as LinkState;
}

function saveLink(core: WebCore, state: LinkState | null): void {
  const json = state === null ? '' : JSON.stringify(state);
  core.write_data(LINK_FILE, new TextEncoder().encode(json));
}

function postLink(status: LinkStatus | null): void {
  post({ type: 'link', status });
}

/** Removes what a download left in the library folder: the ZIP or the patch. */
async function discardDownload(download: Download | null): Promise<void> {
  if (download === null || download.kind === 'not_modified') return;
  await removeQuietly(
    await opfsDir('notae-library'),
    download.kind === 'fetched' ? DOWNLOAD_FILE : PATCH_DIR,
  );
}

/** Drops what the saved link is doing: a running check ends and its result goes, as does an update that waits. */
async function dropLinkWork(): Promise<void> {
  linkEpoch++;
  // A running check ends first: it writes into the same folder an import downloads into.
  await checking;
  const update = waiting;
  waiting = null;
  await discardDownload(update);
}

/** Forgets the link and any update it brought that waits; the scores it brought stay. */
async function forgetLink(core: WebCore): Promise<void> {
  await dropLinkWork();
  saveLink(core, null);
  postLink(null);
}

/** Downloads the ZIP behind [url] and makes it the library, as a chosen ZIP is; with [keepUpdated] it is kept up to date. */
async function importLink(core: WebCore, url: string, keepUpdated: boolean): Promise<void> {
  if (importing) {
    console.warn('notae: an import is already running; ignoring', url);
    return;
  }
  importing = true;
  const name = linkName(url);
  post({ type: 'import', state: { kind: 'downloading', name, read: 0, total: -1 } });
  try {
    // The saved link stays until the new library is in: a failed download keeps it and its updates.
    await dropLinkWork();
    const library = await opfsDir('notae-library');
    const download = await downloadLink(url, null, library, (read, total) =>
      post({ type: 'import', state: { kind: 'downloading', name, read, total } }),
    );
    if (download.kind !== 'fetched')
      throw new LinkError('http', 'not modified, with nothing asked');
    post({ type: 'import', state: { kind: 'unpacking', name } });
    let replaced: boolean;
    try {
      // A short link names its file only once it is followed.
      const files = [url, download.target].map(linkFile);
      replaced = await replaceLibrary(core, (dir) => unpackZip(download.zip, dir), name, files);
    } finally {
      await removeQuietly(library, DOWNLOAD_FILE);
    }
    if (!replaced) {
      restoreLinkStatus(core);
    } else if (keepUpdated) {
      const now = Date.now();
      const { target, etag, lastModified, sha256 } = download;
      saveLink(core, { url, target, etag, lastModified, sha256, checkedAt: now });
      postLink({ url, checkedAt: now, result: 'up_to_date', read: 0, total: -1 });
    } else {
      // The library no longer comes from the saved link.
      saveLink(core, null);
      postLink(null);
    }
  } catch (error) {
    if (!(error instanceof LinkError)) throw error;
    console.warn('notae: link download failed:', error.message);
    restoreLinkStatus(core);
    post({ type: 'import', state: { kind: 'linkFailed', reason: error.reason, url, keepUpdated } });
  } finally {
    importing = false;
  }
}

/**
 * Shows the saved link, if any, as it was last checked: on start, and after a failed import, which dropped a check or
 * an update that had a status on show.
 */
function restoreLinkStatus(core: WebCore): void {
  const link = savedLink(core);
  if (link === null) return;
  postLink({ url: link.url, checkedAt: link.checkedAt, result: 'up_to_date', read: 0, total: -1 });
}

/** The library's manifest, null without a library. */
function currentManifest(core: WebCore): Manifest | null {
  const json = core.library_manifest();
  return json === undefined ? null : (JSON.parse(json) as Manifest);
}

/**
 * Asks the link whether its ZIP changed: on the user's request ([manual]) at once, otherwise at most hourly and off
 * mobile data. A changed ZIP is downloaded and waits until no score is open (applyIfIdle).
 */
function checkLink(core: WebCore, manual: boolean): void {
  const state = savedLink(core);
  const manifest = currentManifest(core);
  if (state === null || manifest === null || waiting !== null || importing || checking !== null)
    return;
  if (!shouldCheck(manual, Date.now(), state.checkedAt)) return;
  checking = runCheck(core, state, manifest).finally(() => {
    checking = null;
    applyIfIdle(core);
  });
}

async function runCheck(core: WebCore, state: LinkState, manifest: Manifest): Promise<void> {
  const epoch = linkEpoch;
  const status = (result: LinkStatus['result'], checkedAt: number, read = 0, total = -1) => {
    if (epoch === linkEpoch) postLink({ url: state.url, checkedAt, result, read, total });
  };
  status('checking', state.checkedAt);
  const now = Date.now();
  let download: Download | null = null;
  let result: LinkStatus['result'];
  try {
    const library = await opfsDir('notae-library');
    download = await checkLinkIncremental(state.url, state, manifest, library, (read, total) =>
      status('checking', state.checkedAt, read, total),
    );
    const { target } = download;
    const changed =
      (download.kind === 'patched' && download.changed.length + download.removed.length > 0) ||
      (download.kind === 'fetched' && download.sha256 !== state.sha256);
    if (changed) {
      result = 'waiting';
    } else {
      result = 'up_to_date';
      const known =
        download.kind === 'not_modified'
          ? {}
          : { etag: download.etag, lastModified: download.lastModified };
      if (epoch === linkEpoch) saveLink(core, { ...state, ...known, target, checkedAt: now });
    }
  } catch (error) {
    console.warn('notae: link check failed:', error);
    result = error instanceof LinkError && error.reason === 'offline' ? 'offline' : 'failed';
  }
  // The link was forgotten or replaced meanwhile: its update is not wanted.
  if (epoch !== linkEpoch || result !== 'waiting') {
    await discardDownload(download);
    if (epoch !== linkEpoch) return;
  } else {
    waiting = download;
  }
  status(result, result === 'offline' || result === 'failed' ? state.checkedAt : now);
}

/** Applies a waiting update when no score is open, no scan runs and nothing else changes the library. */
function applyIfIdle(core: WebCore): void {
  const busy = latest !== null && (latest.viewer !== null || latest.banner.busy);
  if (waiting === null || importing || checking !== null || busy) return;
  const update = waiting;
  waiting = null;
  importing = true;
  void applyUpdate(core, update)
    .catch(fatal)
    .finally(() => {
      importing = false;
      pump(core);
    });
}

async function applyUpdate(core: WebCore, update: Download): Promise<void> {
  const epoch = linkEpoch;
  const state = savedLink(core);
  const manifest = currentManifest(core);
  if (state === null || manifest === null || update.kind === 'not_modified') {
    await discardDownload(update);
    return;
  }
  const now = Date.now();
  const library = await opfsDir('notae-library');
  try {
    if (update.kind === 'fetched') {
      await commitLibrary(core, (dir) => unpackZip(update.zip, dir), library);
    } else {
      const pending = async (paths: string[] | null) =>
        core.write_data(
          PATCH_PENDING_FILE,
          new TextEncoder().encode(paths ? JSON.stringify(paths) : ''),
        );
      // Part-way failed: what was copied is in the library, so its files are re-hashed and committed at once.
      const { manifest: next, failure } = await patchLibrary(update, manifest, library, pending);
      core.set_library(JSON.stringify(next), await library.read(`${next.dir}/${SIDECAR_FILE}`));
      await pending(null);
      if (failure !== null) throw failure;
    }
    // Forgotten meanwhile: the scores stay, the link does not come back.
    if (epoch !== linkEpoch) return;
    saveLink(core, {
      ...state,
      target: update.target,
      etag: update.etag,
      lastModified: update.lastModified,
      // A patched library no longer matches one whole ZIP's hash.
      sha256: update.kind === 'fetched' ? update.sha256 : null,
      checkedAt: now,
    });
    postLink({ url: state.url, checkedAt: now, result: 'updated', read: 0, total: -1 });
  } catch (error) {
    console.warn('notae: link update failed:', error);
    if (epoch === linkEpoch)
      postLink({
        url: state.url,
        checkedAt: state.checkedAt,
        result: 'failed',
        read: 0,
        total: -1,
      });
  } finally {
    // Files a patch replaced before a failure are already in the library.
    rescan(core);
    await discardDownload(update);
  }
}

/** Scans the library again; the last scan's result, still on show, would refuse it. */
function rescan(core: WebCore): void {
  if (latest?.banner.acknowledge_enabled === true) {
    core.dispatch(JSON.stringify({ type: 'AcknowledgeOperation' }));
  }
  core.dispatch(JSON.stringify({ type: 'Rescan' }));
  scanned = true;
}

/** Finishes an update that stopped half-way (the tab closed): re-hashes the files it was changing. */
async function repairInterruptedPatch(core: WebCore): Promise<void> {
  const bytes = core.read_data(PATCH_PENDING_FILE);
  const manifest = currentManifest(core);
  if (bytes === undefined || bytes.length === 0 || manifest === null) return;
  try {
    const library = await opfsDir('notae-library');
    const paths = JSON.parse(new TextDecoder().decode(bytes)) as string[];
    const next = await repairPatch(paths, manifest, library);
    core.set_library(JSON.stringify(next), await library.read(`${next.dir}/${SIDECAR_FILE}`));
    core.write_data(PATCH_PENDING_FILE, new Uint8Array());
    rescan(core);
  } catch (error) {
    // Tried again on the next start; the library opens as it is meanwhile.
    console.warn('notae: cannot repair the interrupted update:', error);
  }
}

/** Posts what the core told the host since the last call. */
function postOutbox(core: WebCore): void {
  for (const item of JSON.parse(core.take_outbox()) as Outgoing[]) {
    if (item.type === 'snapshot') {
      if (item.snapshot.banner.busy) scanned = true;
      latest = item.snapshot;
      if (!snapshots.fresh(item.snapshot)) continue;
    } else if (takeSyncEffect(item.effect, syncHost(core))) {
      continue;
    }
    post(item);
  }
}

/** Cuts the sync round that runs off from its server. */
let roundCut = new AbortController();

const syncRounds = new SyncScheduler(async () => {
  roundCut = new AbortController();
  const { signal } = roundCut;
  const core = await ready;
  await runRound(
    {
      sync_next_request_json: () => core.sync_next_request_json(),
      sync_handle_response: (status, body) => {
        core.sync_handle_response(status, body);
        postOutbox(core);
        pump(core);
      },
      sync_transport_failed: (detail) => {
        core.sync_transport_failed(detail);
        postOutbox(core);
      },
    },
    fetch,
    signal,
  );
});

/** [begin] for syncRounds: the page sees the round begin before its first answer comes. */
function beginning(core: WebCore, begin: () => boolean): () => boolean {
  return () => {
    const begun = begin();
    postOutbox(core);
    return begun;
  };
}

/** Runs the sync round [begin] begins, once no other runs. */
function syncRound(core: WebCore, begin: () => boolean): void {
  syncRounds.run(beginning(core, begin)).catch(fatal);
}

/**
 * Runs the first round of Create or Join, or posts why [begin] refused it. Nothing when sync is on by its turn: a second
 * tap would put a new chain in place of the first one's, which no device could then delete.
 */
function syncFirstRound(core: WebCore, begin: () => string | undefined): void {
  syncRound(core, () => {
    postOutbox(core); // brings [latest] up to date
    if (latest?.sync.phase !== 'Off') return false;
    const error = begin();
    if (error !== undefined) post({ type: 'syncFailed', error: JSON.parse(error) as SyncError });
    return error === undefined;
  });
}

/** What the core's sync effects do here. A secret that cannot be kept costs only the next start: sync is off then. */
function syncHost(core: WebCore): Parameters<typeof takeSyncEffect>[1] {
  return {
    save: (secret) =>
      void saveSecret(secret).catch((error) =>
        console.warn('notae: cannot keep the sync secret:', error),
      ),
    forget: () =>
      void forgetSecret().catch((error) =>
        console.warn('notae: cannot forget the sync secret:', error),
      ),
    soon: () =>
      syncRounds.soon(
        beginning(core, () => core.sync_start_round('LocalChange')),
        fatal,
      ),
  };
}

/** Turns sync back on from the kept secret, if any. */
async function resumeSync(core: WebCore): Promise<void> {
  try {
    const secret = await loadSecret();
    if (secret !== null) core.sync_resume(secret.server, secret.seedHex);
  } catch (error) {
    console.warn('notae: cannot read the sync secret:', error);
  }
}

/** A pump is scheduled: the core has more to do, such as the next part of a scan. */
let pumpScheduled = false;

/**
 * Does the core's work one core.pump() per task, so messages are answered between the parts of a scan: while the core
 * has more to do the next pump is scheduled, and once it is idle the back-fill list and a waiting update go out.
 */
function pump(core: WebCore): void {
  if (pumpScheduled) return; // the scheduled pump carries on
  const start = performance.now();
  const more = core.pump();
  if (performance.now() - start > 50) performance.measure('notae:pump', { start });
  postOutbox(core);
  if (more) {
    pumpScheduled = true;
    setTimeout(() => {
      pumpScheduled = false;
      try {
        pump(core);
      } catch (error) {
        fatal(error);
      }
    }, 0);
    return;
  }
  if (scanned && latest?.banner.busy === false) {
    scanned = false;
    postBackfill(core);
  }
  applyIfIdle(core);
}

/** The keys in web/backfill-tried.json; none when it is missing or unreadable. */
function triedKeys(core: WebCore): string[] {
  const bytes = core.read_data(BACKFILL_TRIED_FILE);
  if (bytes === undefined || bytes.length === 0) return [];
  try {
    const keys: unknown = JSON.parse(new TextDecoder().decode(bytes));
    return Array.isArray(keys) ? keys.filter((key) => typeof key === 'string') : [];
  } catch (error) {
    console.warn('notae: cannot read the tried scores; trying them again:', error);
    return [];
  }
}

function backfillNeeded(core: WebCore): Backfill[] {
  return JSON.parse(core.backfill_needed_json()) as Backfill[];
}

/** Tells the main thread which scores still need their text or thumbnail, leaving out those it tried. */
function postBackfill(core: WebCore): void {
  const tried = new Set(triedKeys(core));
  post({ type: 'backfill', items: backfillNeeded(core).filter((b) => !tried.has(b.note_key)) });
}

/** Adds [keys] to the tried ones, keeping only keys that still need something. */
function addTried(core: WebCore, keys: string[]): void {
  const needed = new Set(backfillNeeded(core).map((b) => b.note_key));
  const kept = new Set([...triedKeys(core), ...keys].filter((key) => needed.has(key)));
  core.write_data(BACKFILL_TRIED_FILE, new TextEncoder().encode(JSON.stringify([...kept])));
}

async function handle(core: WebCore, m: Exclude<ToWorker, { type: 'core' }>): Promise<void> {
  switch (m.type) {
    case 'importZip':
      await importZip(core, m.file);
      break;
    case 'importFolder':
      await importFolder(core, m.folder);
      break;
    case 'dispatch':
      core.dispatch(JSON.stringify(m.action));
      if (m.action.type === 'Rescan') scanned = true;
      break;
    case 'flush':
      flushes?.flushNow();
      if (m.id !== undefined) post({ type: 'flushed', id: m.id });
      break;
    case 'back':
      post({ type: 'back', id: m.id, handled: core.back() });
      break;
    case 'readData':
      post({ type: 'data', id: m.id, bytes: core.read_data(m.name) ?? null });
      break;
    case 'storeTexts':
      core.store_page_texts(JSON.stringify(m.texts));
      break;
    case 'storeThumbnail':
      try {
        core.store_thumbnail(m.noteKey, m.png);
      } catch (error) {
        // No room, say: the score keeps its placeholder.
        console.warn('notae: cannot store a thumbnail:', error);
      }
      break;
    case 'backfillTried':
      addTried(core, m.keys);
      break;
    case 'pdfOpened':
      core.pdf_opened(m.error === null ? null : JSON.stringify(m.error));
      break;
    case 'fileWritten':
      core.file_written(m.error);
      break;
    case 'importFileRead':
      core.import_file_read(m.text);
      break;
    case 'importFileFailed':
      core.import_file_failed(m.detail);
      break;
    case 'downloadLink':
      await importLink(core, m.url, m.keepUpdated);
      break;
    case 'checkLink':
      checkLink(core, m.manual);
      break;
    case 'stopLink':
      await forgetLink(core);
      break;
    case 'syncCreate':
      syncFirstRound(core, () => core.sync_create(m.server));
      break;
    case 'syncJoin':
      syncFirstRound(core, () => core.sync_join(m.server, m.words));
      break;
    case 'syncNow':
      syncRound(core, () => core.sync_start_round('Manual'));
      break;
    case 'syncForeground':
      syncRound(core, () => core.sync_start_round('Foreground'));
      break;
    case 'syncSetKinds':
      core.sync_set_kinds_json(JSON.stringify(m.kinds));
      break;
    case 'syncLeave':
      core.sync_leave();
      // Its server may be silent; a new Create or Join must not wait for it.
      roundCut.abort();
      break;
    case 'syncDelete':
      syncRound(core, () => core.sync_delete_chain());
      break;
    case 'syncWords':
      post({ type: 'syncWords', id: m.id, words: core.sync_words() ?? null });
      break;
    case 'syncQr': {
      const matrix = core.sync_qr_json();
      post({
        type: 'syncQr',
        id: m.id,
        matrix: matrix === undefined ? null : (JSON.parse(matrix) as QrMatrix),
      });
      break;
    }
    case 'decodeQr': {
      const payload = core.sync_decode_qr_json(m.gray, m.width, m.height);
      post({
        type: 'qrPayload',
        id: m.id,
        payload: payload === undefined ? null : (JSON.parse(payload) as QrPayload),
      });
      break;
    }
  }
}

/** The core the page compiled, from its first message: the Worker does not download it again. */
let received: (module: WebAssembly.Module) => void = () => {};
const compiled = new Promise<WebAssembly.Module>((resolve) => (received = resolve));

async function start(): Promise<WebCore> {
  await init({ module_or_path: await compiled });
  // The pool must be SQLite's default VFS before the core opens a database: opened earlier,
  // SQLite would silently use another VFS and keep nothing.
  await installStorage();
  const core = new WebCore();
  const dir = libraryDir(core);
  await removeLeftovers(dir);
  await repairInterruptedPatch(core);
  post({ type: 'library', dir });
  latest = JSON.parse(core.snapshot_json()) as Snapshot;
  snapshots.fresh(latest);
  post({ type: 'snapshot', snapshot: latest });
  restoreLinkStatus(core);
  pump(core);
  postBackfill(core);
  checkLink(core, false);
  await resumeSync(core);
  postOutbox(core);
  setInterval(() => {
    try {
      pump(core);
    } catch (error) {
      fatal(error);
    }
  }, PUMP_INTERVAL_MS);
  return core;
}

const ready = start();
ready.catch(fatal);

onmessage = async (event: MessageEvent<ToWorker>) => {
  const m = event.data;
  if (m.type === 'core') {
    received(m.module);
    return;
  }
  let core: WebCore;
  try {
    core = await ready;
  } catch {
    return; // start() failed and said so
  }
  try {
    await handle(core, m);
    pump(core);
  } catch (error) {
    fatal(error);
  }
};
