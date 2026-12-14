// Sync's rounds for the Worker: sends the core's requests, spaces the rounds out and does the sync
// effects that must not reach the page. The core decides what to send and what an answer means.
import type { Effect } from '../lib/core/types';
import type { SyncSecret } from './sync-secret';

/** How long a local change waits for more before they are synced together. */
export const CHANGE_DEBOUNCE_MS = 5_000;

/** A server that sends nothing for this long is gone: a round left waiting would block every later one. */
const SILENCE_MS = 120_000;

/**
 * The largest answer read, and the largest error body (the core only needs its short JSON reason). The server is
 * whatever address the user typed; 64 MiB, with the copies the core makes of it, still fits in a phone's tab.
 */
const MAX_RESPONSE_BYTES = 64 * 1024 * 1024;
const MAX_ERROR_BYTES = 64 * 1024;

/** What a round asks of `WebCore`. */
export type SyncCore = {
  sync_next_request_json(): string | undefined;
  sync_handle_response(status: number, body: string): void;
  sync_transport_failed(detail: string): void;
};

/** The core's `HttpRequest`. */
type HttpRequest = { method: string; url: string; bearer: string; body: string | null };

/**
 * Sends the core's requests one by one until the round is over. Any failure to get an answer ends it, as does [cut],
 * which gives up the request in flight.
 */
export async function runRound(
  core: SyncCore,
  fetchFn: typeof fetch,
  cut?: AbortSignal,
): Promise<void> {
  for (;;) {
    const next = core.sync_next_request_json();
    if (next === undefined) return;
    let answer: { status: number; body: string };
    try {
      answer = await exchange(JSON.parse(next) as HttpRequest, fetchFn, cut);
    } catch (error) {
      console.warn('notae: sync request failed:', error);
      core.sync_transport_failed(String(error));
      continue;
    }
    core.sync_handle_response(answer.status, answer.body);
  }
}

async function exchange(
  { method, url, bearer, body }: HttpRequest,
  fetchFn: typeof fetch,
  cut?: AbortSignal,
): Promise<{ status: number; body: string }> {
  const stop = new AbortController();
  const giveUp = () => stop.abort(new Error('the sync server does not answer'));
  const cutOff = () => stop.abort(new Error('sync was turned off'));
  if (cut?.aborted) cutOff();
  cut?.addEventListener('abort', cutOff);
  let timer = setTimeout(giveUp, SILENCE_MS);
  try {
    const response = await fetchFn(url, {
      method,
      headers: { Authorization: `Bearer ${bearer}`, 'Content-Type': 'application/json' },
      body,
      // The token never goes to an address the core did not name.
      redirect: 'error',
      cache: 'no-store',
      signal: stop.signal,
    });
    const limit = response.ok ? MAX_RESPONSE_BYTES : MAX_ERROR_BYTES;
    const text = await readText(response, limit, () => {
      clearTimeout(timer);
      timer = setTimeout(giveUp, SILENCE_MS);
    });
    return { status: response.status, body: text };
  } finally {
    clearTimeout(timer);
    cut?.removeEventListener('abort', cutOff);
  }
}

/** [response]'s body, calling [onChunk] as it comes; throws once it is longer than [limit] bytes. */
async function readText(response: Response, limit: number, onChunk: () => void): Promise<string> {
  const reader = response.body?.getReader();
  if (reader === undefined) return '';
  const decoder = new TextDecoder();
  let text = '';
  let got = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) return text + decoder.decode();
    onChunk();
    got += value.length;
    if (got > limit) {
      void reader.cancel().catch(() => undefined);
      throw new Error(`the sync server sent more than ${limit} bytes`);
    }
    text += decoder.decode(value, { stream: true });
  }
}

/** Runs one round at a time, in the order asked for; [round] sends a begun round's requests. */
export class SyncScheduler {
  #round: () => Promise<void>;
  #last: Promise<void> = Promise.resolve();
  #soon: ReturnType<typeof setTimeout> | undefined;

  constructor(round: () => Promise<void>) {
    this.#round = round;
  }

  /** Once no other round runs, begins one with [begin] (false when there is none to run) and runs it. */
  run(begin: () => boolean): Promise<void> {
    const run = this.#last.then(async () => {
      if (begin()) await this.#round();
    });
    this.#last = run.catch(() => undefined);
    return run;
  }

  /** [run] after the last of the changes that come close together. */
  soon(begin: () => boolean, onError: (error: unknown) => void = () => undefined): void {
    clearTimeout(this.#soon);
    this.#soon = setTimeout(() => void this.run(begin).catch(onError), CHANGE_DEBOUNCE_MS);
  }
}

/**
 * Does [effect] and returns true when it is the Worker's to do: the secret is kept here, as soon as the core asks, and
 * never reaches the page.
 */
export function takeSyncEffect(
  effect: Effect,
  host: { save: (secret: SyncSecret) => void; forget: () => void; soon: () => void },
): boolean {
  switch (effect.type) {
    case 'StoreSyncSecret':
      host.save({ server: effect.server, seedHex: effect.seed_hex });
      return true;
    case 'ForgetSyncSecret':
      host.forget();
      return true;
    case 'SyncSoon':
      host.soon();
      return true;
    default:
      return false;
  }
}
