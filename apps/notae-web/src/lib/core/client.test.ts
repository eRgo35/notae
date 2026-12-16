import { expect, test, vi } from 'vitest';
import type { FromWorker, ToWorker } from '../protocol';
import golden from './golden-library.json';
import { CoreClient, reuseRows } from './client';
import type { Row, Snapshot } from './types';

const rows = (golden as Snapshot).rows;
const copy = (list: Row[]): Row[] => structuredClone(list);

test('reuses_unchanged_row_objects', () => {
  const next = copy(rows);
  const reused = reuseRows(rows, next);
  expect(reused).toHaveLength(rows.length);
  reused.forEach((row, i) => expect(row).toBe(rows[i]));
});

test('a changed row is the new object, the others are reused', () => {
  const next = copy(rows);
  next[1] = { ...next[1]!, favorite: !next[1]!.favorite };
  const reused = reuseRows(rows, next);
  expect(reused[0]).toBe(rows[0]);
  expect(reused[1]).toBe(next[1]);
  expect(reused[1]).not.toBe(rows[1]);
});

test('a row whose snippet changed is not reused', () => {
  const before = [{ ...rows[0]!, snippet: { before: 'a', hit: 'b', after: 'c' } }];
  const next = [{ ...rows[0]!, snippet: { before: 'a', hit: 'bb', after: 'c' } }];
  expect(reuseRows(before, next)[0]).toBe(next[0]);
});

test('rows keep the new order, and new rows come through', () => {
  const next = copy(rows).reverse();
  const reused = reuseRows(rows.slice(1), next);
  expect(reused.map((row) => row.selection_id)).toEqual(next.map((row) => row.selection_id));
  expect(reused.at(-1)).toBe(next.at(-1)); // rows[0] was not shown before
  expect(reused[0]).toBe(rows.at(-1));
});

/** A client on a stand-in Worker that records what it is sent and whether it was terminated. */
function onFakeWorker() {
  const worker = {
    sent: [] as ToWorker[],
    terminated: false,
    onmessage: null as ((event: { data: FromWorker }) => void) | null,
    onerror: null as unknown,
    postMessage(m: ToWorker) {
      this.sent.push(m);
    },
    terminate() {
      this.terminated = true;
    },
  };
  const heard: FromWorker[] = [];
  const Client = CoreClient as unknown as new (
    w: unknown,
    on: (m: FromWorker) => void,
  ) => CoreClient;
  const client = new Client(worker, (m) => heard.push(m));
  return { client, worker, heard };
}

test('stop_flushes_before_it_terminates', async () => {
  const { client, worker, heard } = onFakeWorker();
  client.stop();
  // A message still waiting in the Worker is dropped by terminate(): it waits for the flush's answer.
  const flush = worker.sent.at(-1);
  expect(flush).toMatchObject({ type: 'flush' });
  expect(worker.terminated).toBe(false);
  // What the Worker says meanwhile no longer reaches the page.
  worker.onmessage!({ data: { type: 'library', dir: null } });
  expect(heard).toEqual([]);
  worker.onmessage!({ data: { type: 'flushed', id: (flush as { id: number }).id } });
  await vi.waitFor(() => expect(worker.terminated).toBe(true));
});

test('stop_clears_its_wait_once_the_flush_is_answered', async () => {
  vi.useFakeTimers();
  try {
    const { client, worker } = onFakeWorker();
    client.stop();
    expect(vi.getTimerCount()).toBe(1);
    const flush = worker.sent.at(-1) as { id: number };
    worker.onmessage!({ data: { type: 'flushed', id: flush.id } });
    await vi.advanceTimersByTimeAsync(0);
    expect(worker.terminated).toBe(true);
    expect(vi.getTimerCount()).toBe(0);
  } finally {
    vi.useRealTimers();
  }
});

test('stop_terminates_a_worker_that_does_not_answer', async () => {
  vi.useFakeTimers();
  try {
    const { client, worker } = onFakeWorker();
    client.stop();
    expect(worker.terminated).toBe(false);
    await vi.advanceTimersByTimeAsync(1000);
    expect(worker.terminated).toBe(true);
  } finally {
    vi.useRealTimers();
  }
});
