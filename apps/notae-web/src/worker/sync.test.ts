import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import type { Effect } from '../lib/core/types';
import { CHANGE_DEBOUNCE_MS, runRound, SyncScheduler, takeSyncEffect, type SyncCore } from './sync';

const BEARER = 'cd'.repeat(32);
const request = (method: string, body: string | null = null) =>
  JSON.stringify({
    method,
    url: 'https://sync.example/v1/chains/00/records',
    bearer: BEARER,
    body,
  });

/** A core that has [requests] to send and writes down what it is told. */
function fakeCore(requests: string[]) {
  const told: (['answer', number, string] | ['failed', string])[] = [];
  const core: SyncCore = {
    sync_next_request_json: () => requests.shift(),
    sync_handle_response: (status, body) => void told.push(['answer', status, body]),
    sync_transport_failed: (detail) => {
      told.push(['failed', detail]);
      requests.length = 0;
    },
  };
  return { core, told };
}

const answering = (...responses: (() => Promise<Response>)[]) =>
  vi.fn<typeof fetch>(() => responses.shift()!());

beforeEach(() => void vi.spyOn(console, 'warn').mockImplementation(() => {}));

afterEach(() => {
  vi.restoreAllMocks();
  vi.useRealTimers();
});

test('runRound_sends_bearer_and_no_redirects', async () => {
  const { core, told } = fakeCore([request('GET'), request('POST', '{"records":[]}')]);
  const fetchFn = answering(
    async () => new Response('{"more":false}'),
    async () => new Response('{"error":"deleted"}', { status: 410 }),
  );
  await runRound(core, fetchFn);
  expect(fetchFn.mock.calls.map(([url]) => url)).toEqual([
    'https://sync.example/v1/chains/00/records',
    'https://sync.example/v1/chains/00/records',
  ]);
  const common = {
    headers: { Authorization: `Bearer ${BEARER}`, 'Content-Type': 'application/json' },
    redirect: 'error',
    cache: 'no-store',
  };
  expect(fetchFn.mock.calls[0]![1]).toMatchObject({ ...common, method: 'GET', body: null });
  expect(fetchFn.mock.calls[1]![1]).toMatchObject({
    ...common,
    method: 'POST',
    body: '{"records":[]}',
  });
  expect(told).toEqual([
    ['answer', 200, '{"more":false}'],
    ['answer', 410, '{"error":"deleted"}'],
  ]);
});

test('runRound_reports_typeerror_as_transport_failure', async () => {
  const { core, told } = fakeCore([request('GET'), request('GET')]);
  const fetchFn = answering(() => Promise.reject(new TypeError('Failed to fetch')));
  await runRound(core, fetchFn);
  expect(told).toEqual([['failed', 'TypeError: Failed to fetch']]);
  expect(fetchFn).toHaveBeenCalledTimes(1);
});

test('runRound_refuses_an_answer_over_the_cap', async () => {
  const endless = (status: number) => {
    let sent = 0;
    const body = new ReadableStream<Uint8Array>({
      pull: (controller) => {
        sent += 1 << 20;
        controller.enqueue(new Uint8Array(1 << 20));
      },
    });
    return { response: new Response(body, { status }), sent: () => sent };
  };
  for (const [status, limit] of [
    [200, 64 << 20],
    [500, 64 << 10],
  ] as const) {
    const { core, told } = fakeCore([request('GET')]);
    const { response, sent } = endless(status);
    await runRound(core, async () => response);
    expect(told).toHaveLength(1);
    expect(told[0]![0]).toBe('failed');
    // It stops reading soon after the cap.
    expect(sent()).toBeLessThanOrEqual(limit + (4 << 20));
  }
});

test('runRound_gives_up_on_a_server_that_goes_silent', async () => {
  vi.useFakeTimers();
  const { core, told } = fakeCore([request('GET')]);
  const round = runRound(
    core,
    (_, init) =>
      new Promise((_, reject) =>
        init!.signal!.addEventListener('abort', () => reject(init!.signal!.reason)),
      ),
  );
  await vi.advanceTimersByTimeAsync(120_000);
  await round;
  expect(told).toHaveLength(1);
  expect(told[0]![0]).toBe('failed');
});

test('runRound_ends_at_once_when_it_is_cut', async () => {
  const cut = new AbortController();
  const signals: AbortSignal[] = [];
  const hanging: typeof fetch = (_, init) =>
    new Promise((_, reject) => {
      signals.push(init!.signal!);
      init!.signal!.addEventListener('abort', () => reject(init!.signal!.reason));
    });
  const { core, told } = fakeCore([request('GET')]);
  const round = runRound(core, hanging, cut.signal);
  await Promise.resolve();
  expect(signals[0]!.aborted).toBe(false);
  cut.abort();
  await round;
  expect(told).toHaveLength(1);
  expect(told[0]![0]).toBe('failed');
});

test('scheduler_debounces_changes_to_one_round', async () => {
  vi.useFakeTimers();
  const round = vi.fn(async () => {});
  const begin = vi.fn(() => true);
  const scheduler = new SyncScheduler(round);
  scheduler.soon(begin);
  await vi.advanceTimersByTimeAsync(CHANGE_DEBOUNCE_MS - 1);
  scheduler.soon(begin);
  await vi.advanceTimersByTimeAsync(CHANGE_DEBOUNCE_MS - 1);
  expect(begin).not.toHaveBeenCalled();
  await vi.advanceTimersByTimeAsync(1);
  expect(begin).toHaveBeenCalledTimes(1);
  expect(round).toHaveBeenCalledTimes(1);
  expect(CHANGE_DEBOUNCE_MS).toBe(5_000);
});

test('scheduler_never_overlaps_rounds', async () => {
  const log: string[] = [];
  const finish: (() => void)[] = [];
  const scheduler = new SyncScheduler(() => {
    log.push('round');
    return new Promise((resolve) => finish.push(resolve));
  });
  const begin = (name: string, ok = true) =>
    scheduler.run(() => {
      log.push(name);
      return ok;
    });
  const first = begin('first');
  const refused = begin('refused', false);
  const last = begin('last');
  await new Promise((resolve) => setTimeout(resolve));
  expect(log).toEqual(['first', 'round']);
  finish[0]!();
  await Promise.all([first, refused]);
  await new Promise((resolve) => setTimeout(resolve));
  expect(log).toEqual(['first', 'round', 'refused', 'last', 'round']);
  finish[1]!();
  await last;
});

test('scheduler_goes_on_after_a_round_that_threw', async () => {
  const round = vi.fn(async () => {});
  const scheduler = new SyncScheduler(round);
  const broken = scheduler.run(() => {
    throw new Error('broken');
  });
  await expect(broken).rejects.toThrow('broken');
  await scheduler.run(() => true);
  expect(round).toHaveBeenCalledTimes(1);
});

test('the_secret_and_SyncSoon_are_not_forwarded_to_the_page', () => {
  const done: unknown[] = [];
  const host = {
    save: (secret: unknown) => done.push(secret),
    forget: () => done.push('forget'),
    soon: () => done.push('soon'),
  };
  const effects: Effect[] = [
    { type: 'StoreSyncSecret', server: 'https://sync.example', seed_hex: 'ab' },
    { type: 'ForgetSyncSecret' },
    { type: 'SyncSoon' },
    { type: 'ApplyLanguage', tag: 'pl' },
    { type: 'OpenUrl', url: 'https://example.com' },
  ];
  expect(effects.filter((effect) => !takeSyncEffect(effect, host)).map((e) => e.type)).toEqual([
    'ApplyLanguage',
    'OpenUrl',
  ]);
  expect(done).toEqual([{ server: 'https://sync.example', seedHex: 'ab' }, 'forget', 'soon']);
});
