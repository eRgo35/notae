// The core's Worker: runs the wasm core over the OPFS SQLite pool and talks to the main thread
// through src/lib/protocol.ts. The core runs under Driver::Pump, so its background work happens
// only in pump(), which this Worker calls after every message and once a second.
import init, { install_storage, WebCore } from '../wasm/pkg/notae_web.js';
import type { Outgoing, Snapshot } from '../lib/core/types';
import type { FromWorker, ToWorker } from '../lib/protocol';

const STORAGE_RETRY_MS = 250;
const STORAGE_WAIT_MS = 5000;
const PUMP_INTERVAL_MS = 1000;
const LIBRARY_DIR = 'notae-library';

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
  const root = await navigator.storage.getDirectory();
  let library: FileSystemDirectoryHandle;
  try {
    library = await root.getDirectoryHandle(LIBRARY_DIR);
  } catch {
    return; // no library was ever unpacked
  }
  for await (const name of library.keys()) {
    if (/^g\d+$/.test(name) && name !== keep) await library.removeEntry(name, { recursive: true });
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

function handle(core: WebCore, m: ToWorker): void {
  switch (m.type) {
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
      // importZip (Task 8), downloadLink, checkLink, stopLink (Task 9), backfillTried (Task 11).
      console.warn('notae: not handled yet', m.type);
  }
}

async function start(): Promise<WebCore> {
  await init();
  // The pool must be SQLite's default VFS before the core opens a database: opened earlier,
  // SQLite would silently use another VFS and keep nothing.
  await installStorage();
  const core = new WebCore();
  const manifest = core.library_manifest();
  const dir = manifest === undefined ? null : (JSON.parse(manifest) as { dir: string }).dir;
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
    handle(core, event.data);
    pump(core);
  } catch (error) {
    fatal(error);
  }
};
