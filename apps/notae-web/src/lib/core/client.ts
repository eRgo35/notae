// The main thread's side of the core's Worker.
import coreUrl from '../../wasm/pkg/notae_web_bg.wasm?url';
import type { FromWorker, ToWorker } from '../protocol';
import type { QrMatrix, QrPayload, Row, Snapshot } from './types';

/** How long stop() waits for the Worker's flush before it terminates the Worker anyway. */
const FLUSH_WAIT_MS = 250;

/**
 * The core, compiled here and sent to each Worker (#177), from the download index.html's inline script started
 * (vite.config.ts), so it is downloaded once; without that script (the dev server), from a fetch of its own.
 */
let compiled: Promise<WebAssembly.Module> | null = null;

/** Compiles the core as it downloads; from its bytes if the server didn't send it as application/wasm. */
async function compileCore(download: Promise<Response>): Promise<WebAssembly.Module> {
  const response = await download;
  if (response.headers.get('content-type')?.startsWith('application/wasm')) {
    return WebAssembly.compileStreaming(response);
  }
  // compileStreaming refuses any other type; wasm-bindgen's own loader falls back the same way.
  return WebAssembly.compile(await response.arrayBuffer());
}

export class CoreClient {
  /** The newest snapshot; an older revision arriving late is dropped. */
  snapshot: Snapshot | null = null;
  #worker: Worker;
  #nextId = 0;
  #replies = new Map<number, (m: FromWorker) => void>();
  /** stop() was called: only answers to questions still come through. */
  #stopped = false;

  private constructor(worker: Worker, onMessage: (m: FromWorker) => void) {
    this.#worker = worker;
    worker.onmessage = (event: MessageEvent<FromWorker>) => {
      const m = event.data;
      if (this.#stopped && !('id' in m)) return;
      if (m.type === 'snapshot') {
        if (this.snapshot !== null && m.snapshot.revision < this.snapshot.revision) return;
        // A row that did not change stays the object it was, so the page leaves its item as it is.
        m.snapshot.rows = reuseRows(this.snapshot?.rows ?? [], m.snapshot.rows);
        this.snapshot = m.snapshot;
      } else if ('id' in m) {
        this.#replies.get(m.id)?.(m);
        this.#replies.delete(m.id);
        return;
      }
      onMessage(m);
    };
    worker.onerror = (event) => {
      if (!this.#stopped) onMessage({ type: 'fatal', message: event.message });
    };
  }

  static start(onMessage: (m: FromWorker) => void): CoreClient {
    const worker = new Worker(new URL('../../worker/worker.ts', import.meta.url), {
      type: 'module',
    });
    const client = new CoreClient(worker, onMessage);
    if (compiled === null) {
      const started = window.notaeCore;
      window.notaeCore = undefined; // a response is read once: a retry downloads again
      compiled = compileCore(started ?? fetch(coreUrl));
    }
    compiled.then(
      (module) => client.send({ type: 'core', module }),
      (error: unknown) => {
        compiled = null; // the next Worker tries again
        if (!client.#stopped) onMessage({ type: 'fatal', message: String(error) });
      },
    );
    return client;
  }

  send(m: ToWorker): void {
    this.#worker.postMessage(m);
  }

  /** The system Back; false when the app has nothing to go back to. */
  async back(): Promise<boolean> {
    const reply = await this.#ask((id) => ({ type: 'back', id }));
    return reply.type === 'back' && reply.handled;
  }

  /** A file the Worker keeps in the core's data files, such as a thumbnail. */
  async readData(name: string): Promise<Uint8Array | null> {
    const reply = await this.#ask((id) => ({ type: 'readData', id, name }));
    return reply.type === 'data' ? reply.bytes : null;
  }

  /** The sync code's 24 words while sync is on: a secret, asked for only to show it. */
  async syncWords(): Promise<string | null> {
    const reply = await this.#ask((id) => ({ type: 'syncWords', id }));
    return reply.type === 'syncWords' ? reply.words : null;
  }

  /** The sync code as a QR code while sync is on: as secret as the words. */
  async syncQr(): Promise<QrMatrix | null> {
    const reply = await this.#ask((id) => ({ type: 'syncQr', id }));
    return reply.type === 'syncQr' ? reply.matrix : null;
  }

  /** The Notae sync code in a grey camera frame, null when there is none. */
  async decodeQr(gray: Uint8Array, width: number, height: number): Promise<QrPayload | null> {
    const reply = await this.#ask((id) => ({ type: 'decodeQr', id, gray, width, height }));
    return reply.type === 'qrPayload' ? reply.payload : null;
  }

  /**
   * Terminates the Worker, which lets go of the database, once it has written what waits to the disk (or after
   * FLUSH_WAIT_MS): terminate() drops the messages a Worker has not read yet, so a flush only sent would be lost.
   */
  stop(): void {
    if (this.#stopped) return;
    this.#stopped = true;
    const worker = this.#worker;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const flushed = this.#ask((id) => ({ type: 'flush', id }));
    const late = new Promise((resolve) => (timer = setTimeout(resolve, FLUSH_WAIT_MS)));
    void Promise.race([flushed, late]).then(() => {
      clearTimeout(timer);
      worker.terminate();
    });
  }

  #ask(message: (id: number) => ToWorker): Promise<FromWorker> {
    const id = this.#nextId++;
    return new Promise((resolve) => {
      this.#replies.set(id, resolve);
      this.send(message(id));
    });
  }
}

/** True when the browser lacks OPFS, Web Locks or raw-deflate decompression. */
export function unsupported(): boolean {
  if (typeof navigator.storage?.getDirectory !== 'function' || !navigator.locks) return true;
  try {
    new DecompressionStream('deflate-raw');
    return false;
  } catch {
    return true;
  }
}

/** [next], with each row equal to one of [previous] (by its selection id) replaced by that row's object. */
export function reuseRows(previous: Row[], next: Row[]): Row[] {
  if (previous.length === 0) return next;
  const before = new Map(previous.map((row) => [row.selection_id, row]));
  return next.map((row) => {
    const old = before.get(row.selection_id);
    return old !== undefined && same(old, row) ? old : row;
  });
}

/** True when the JSON values [a] and [b] are equal. */
function same(a: unknown, b: unknown): boolean {
  if (a === b) return true;
  if (typeof a !== 'object' || typeof b !== 'object' || a === null || b === null) return false;
  if (Array.isArray(a) !== Array.isArray(b)) return false;
  const keys = Object.keys(a);
  if (keys.length !== Object.keys(b).length) return false;
  return keys.every((key) =>
    same((a as Record<string, unknown>)[key], (b as Record<string, unknown>)[key]),
  );
}
