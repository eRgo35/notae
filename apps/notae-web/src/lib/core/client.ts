// The main thread's side of the core's Worker.
import type { FromWorker, ToWorker } from '../protocol';
import type { QrMatrix, QrPayload, Snapshot } from './types';

export class CoreClient {
  /** The newest snapshot; an older revision arriving late is dropped. */
  snapshot: Snapshot | null = null;
  #worker: Worker;
  #nextId = 0;
  #replies = new Map<number, (m: FromWorker) => void>();

  private constructor(worker: Worker, onMessage: (m: FromWorker) => void) {
    this.#worker = worker;
    worker.onmessage = (event: MessageEvent<FromWorker>) => {
      const m = event.data;
      if (m.type === 'snapshot') {
        if (this.snapshot !== null && m.snapshot.revision < this.snapshot.revision) return;
        this.snapshot = m.snapshot;
      } else if ('id' in m) {
        this.#replies.get(m.id)?.(m);
        this.#replies.delete(m.id);
        return;
      }
      onMessage(m);
    };
    worker.onerror = (event) => onMessage({ type: 'fatal', message: event.message });
  }

  static start(onMessage: (m: FromWorker) => void): CoreClient {
    const worker = new Worker(new URL('../../worker/worker.ts', import.meta.url), {
      type: 'module',
    });
    return new CoreClient(worker, onMessage);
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

  /** Terminates the Worker, which lets go of the database at once. */
  stop(): void {
    this.#worker.terminate();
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
