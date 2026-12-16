import { expect, test } from 'vitest';
import { deferFlushes, SnapshotFilter } from './quiet';

/** A stand-in for FileSystemSyncAccessHandle: counts its real flushes and closes. */
class FakeHandle {
  flushed = 0;
  closed = false;
  flush(): void {
    if (this.closed) throw new DOMException('closed', 'InvalidStateError');
    this.flushed++;
  }
  close(): void {
    this.closed = true;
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

test('worker_does_not_post_unchanged_snapshot', () => {
  const filter = new SnapshotFilter();
  expect(filter.fresh({ revision: 1 })).toBe(true);
  expect(filter.fresh({ revision: 1 })).toBe(false);
  expect(filter.fresh({ revision: 2 })).toBe(true);
  expect(filter.fresh({ revision: 2 })).toBe(false);
});
