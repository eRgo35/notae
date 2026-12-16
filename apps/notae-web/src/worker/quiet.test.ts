import { expect, test } from 'vitest';
import { deferFlushes, SnapshotFilter } from './quiet';

/** What the fake handles really did, in order: `flush A`, `write B`, `truncate B`. */
const log: string[] = [];

/** A stand-in for FileSystemSyncAccessHandle: counts its real flushes and closes, and logs flushes and writes. */
class FakeHandle {
  name = '';
  flushed = 0;
  closed = false;
  flush(): void {
    if (this.closed) throw new DOMException('closed', 'InvalidStateError');
    this.flushed++;
    log.push(`flush ${this.name}`);
  }
  close(): void {
    this.closed = true;
  }
  write(buffer: ArrayBufferView): number {
    log.push(`write ${this.name}`);
    return buffer.byteLength;
  }
  truncate(size: number): void {
    log.push(`truncate ${this.name} to ${size}`);
  }
}

function setup() {
  const proto = class extends FakeHandle {}.prototype;
  const timers: (() => void)[] = [];
  const flushes = deferFlushes(proto, (run) => timers.push(run));
  const handle = () => Object.create(proto) as FakeHandle;
  return { flushes, timers, handle };
}

test('flush_is_deferred_and_coalesced', () => {
  const { timers, handle } = setup();
  const a = handle();
  a.flushed = 0;
  a.flush();
  a.flush();
  a.flush();
  expect(a.flushed).toBe(0);
  expect(timers).toHaveLength(1);
  timers[0]!();
  expect(a.flushed).toBe(1);
});

test('flushNow writes every handle with changes at once, and only those', () => {
  const { flushes, handle } = setup();
  const [a, b, c] = [handle(), handle(), handle()];
  for (const h of [a, b, c]) h.flushed = 0;
  a.flush();
  b.flush();
  flushes.flushNow();
  expect([a.flushed, b.flushed, c.flushed]).toEqual([1, 1, 0]);
  flushes.flushNow();
  expect([a.flushed, b.flushed]).toEqual([1, 1]);
});

test('a handle that closes is flushed first', () => {
  const { handle } = setup();
  const a = handle();
  a.flushed = 0;
  a.flush();
  a.close();
  expect(a.flushed).toBe(1);
  expect(a.closed).toBe(true);
});

test('a later batch is scheduled once the first has run', () => {
  const { timers, handle } = setup();
  const a = handle();
  a.flushed = 0;
  a.flush();
  timers[0]!();
  a.flush();
  expect(timers).toHaveLength(2);
  timers[1]!();
  expect(a.flushed).toBe(2);
});

test('a write to another file waits for the flushes it comes after', () => {
  const { timers, handle } = setup();
  const [a, b] = [handle(), handle()];
  a.name = 'A';
  b.name = 'B';
  log.length = 0;
  // A rollback journal's commit: the journal synced, then the database written: the journal's sync goes first.
  a.flush();
  b.write(new Uint8Array(4));
  expect(log).toEqual(['flush A', 'write B']);
  b.flush();
  a.truncate(0);
  expect(log).toEqual(['flush A', 'write B', 'flush B', 'truncate A to 0']);
  // Nothing was left to wait: the batch flushes nothing again.
  for (const run of timers) run();
  expect(log).toHaveLength(4);
});

test('writes to the file that waits still coalesce its flushes', () => {
  const { timers, handle } = setup();
  const a = handle();
  a.name = 'A';
  log.length = 0;
  for (let i = 0; i < 3; i++) {
    a.write(new Uint8Array(4));
    a.flush();
  }
  expect(log).toEqual(['write A', 'write A', 'write A']);
  timers[0]!();
  expect(log).toEqual(['write A', 'write A', 'write A', 'flush A']);
});

test('worker_does_not_post_unchanged_snapshot', () => {
  const filter = new SnapshotFilter();
  expect(filter.fresh({ revision: 1 })).toBe(true);
  expect(filter.fresh({ revision: 1 })).toBe(false);
  expect(filter.fresh({ revision: 2 })).toBe(true);
  expect(filter.fresh({ revision: 2 })).toBe(false);
});
