// The core's Worker: runs the wasm core over the OPFS SQLite pool and talks to the main thread
// through src/lib/protocol.ts. The core runs under Driver::Pump, so its background work happens
// only in pump(), which this Worker calls after every message and once a second.
import init, { install_storage, WebCore } from '../wasm/pkg/notae_web.js';
import type { Outgoing, Snapshot } from '../lib/core/types';
import type { FromWorker, ToWorker } from '../lib/protocol';
import { opfsDir, type Dir } from './dir';
import { unpackZip } from './library';
import { ZipError } from './zip';

const STORAGE_RETRY_MS = 250;
const STORAGE_WAIT_MS = 5000;
const PUMP_INTERVAL_MS = 1000;

/** True while an import runs; another importZip meanwhile is ignored. */
let importing = false;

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
      const busy = String(error).includes('NoModificationAllowedError');
      if (!busy || Date.now() >= deadline) throw error;
      if (!toldBusy) post({ type: 'storageBusy' });
      toldBusy = true;
      await new Promise((resolve) => setTimeout(resolve, STORAGE_RETRY_MS));
    }
  }
}

/** Removes generation folders (`g<millis>`) a replaced or interrupted import left behind. */
async function removeOldGenerations(keep: string | null): Promise<void> {
  const library = await opfsDir('notae-library');
  for (const name of await library.list('')) {
    if (/^g\d+$/.test(name) && name !== keep) await library.remove(name);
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
    await replaceLibrary(core, file);
  } finally {
    importing = false;
  }
}

/**
 * Makes the ZIP [file] the library: unpacked into a new generation, committed by set_library, and only then the old
 * generation removed. A failure keeps everything as it was.
 */
async function replaceLibrary(core: WebCore, file: File): Promise<void> {
  post({ type: 'import', state: { kind: 'unpacking', name: file.name } });
  const library = await opfsDir('notae-library');
  const previous = libraryDir(core);
  try {
    const { manifest, sidecar } = await unpackZip(file, library);
    try {
      core.set_library(JSON.stringify(manifest), sidecar);
    } catch (error) {
      await removeQuietly(library, manifest.dir);
      throw new ZipError('unreadable', String(error));
    }
    post({ type: 'library', dir: manifest.dir });
    if (previous !== null) await removeQuietly(library, previous);
    core.library_root_picked(file.name.replace(/\.zip$/i, ''));
    post({ type: 'import', state: null });
  } catch (error) {
    if (!(error instanceof ZipError)) throw error;
    post({
      type: 'import',
      state: {
        kind: 'failed',
        reason: error.reason,
        ...(error.detail === undefined ? {} : { detail: error.detail }),
      },
    });
  }
}

/** Posts what the core told the host since the last call. */
function postOutbox(core: WebCore): void {
  for (const item of JSON.parse(core.take_outbox()) as Outgoing[]) post(item);
}

function pump(core: WebCore): void {
  while (core.pump()) postOutbox(core);
  postOutbox(core);
}

async function handle(core: WebCore, m: ToWorker): Promise<void> {
  switch (m.type) {
    case 'importZip':
      await importZip(core, m.file);
      break;
    case 'dispatch':
      core.dispatch(JSON.stringify(m.action));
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
      core.store_thumbnail(m.noteKey, m.png);
      break;
    case 'pdfOpened':
      core.pdf_opened(m.error === null ? null : JSON.stringify(m.error));
      break;
    default:
      // downloadLink, checkLink, stopLink (Task 9), backfillTried (Task 11).
      console.warn('notae: not handled yet', m.type);
  }
}

async function start(): Promise<WebCore> {
  await init();
  // The pool must be SQLite's default VFS before the core opens a database: opened earlier,
  // SQLite would silently use another VFS and keep nothing.
  await installStorage();
  const core = new WebCore();
  const dir = libraryDir(core);
  await removeOldGenerations(dir);
  post({ type: 'library', dir });
  post({ type: 'snapshot', snapshot: JSON.parse(core.snapshot_json()) as Snapshot });
  pump(core);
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
  let core: WebCore;
  try {
    core = await ready;
  } catch {
    return; // start() failed and said so
  }
  try {
    await handle(core, event.data);
    pump(core);
  } catch (error) {
    fatal(error);
  }
};
