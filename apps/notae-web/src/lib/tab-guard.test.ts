import { expect, test } from 'vitest';
import { acquireTab } from './tab-guard';

// Two LockManager users in one page: navigator.locks is shared, as between two tabs.
test('a second acquire is elsewhere and take over moves the lock', async () => {
  const a = await acquireTab();
  const b = await acquireTab();
  expect(a.state).toBe('held');
  expect(b.state).toBe('elsewhere');
  const taken = new Promise<void>((r) => a.onTaken(r));
  await b.takeOver();
  await taken;
  expect(b.state).toBe('held');
  expect(a.state).toBe('taken');
});

test('a double take over steals the lock once and is not told it was taken', async () => {
  const b = await acquireTab();
  let taken = false;
  b.onTaken(() => (taken = true));
  await Promise.all([b.takeOver(), b.takeOver()]);
  await new Promise((r) => setTimeout(r, 50));
  expect(b.state).toBe('held');
  expect(taken).toBe(false);
});

/** A LockManager whose `ifAvailable` requests find the lock held [busy] times, then free. */
function lockFreeAfter(busy: number): LockManager & { requests: number } {
  const locks = {
    requests: 0,
    request(_name: string, _options: LockOptions, cb: LockGrantedCallback<unknown>) {
      locks.requests++;
      const free = locks.requests > busy;
      return Promise.resolve(cb(free ? ({ name: 'notae-db', mode: 'exclusive' } as Lock) : null));
    },
  };
  return locks as unknown as LockManager & { requests: number };
}

test('a lock a reload has not let go of yet is asked for again', async () => {
  const locks = lockFreeAfter(2);
  const guard = await acquireTab(locks);
  expect(guard.state).toBe('held');
  expect(locks.requests).toBe(3);
});

test('a lock held for good is elsewhere after about a second', async () => {
  const locks = lockFreeAfter(Infinity);
  const start = performance.now();
  const guard = await acquireTab(locks);
  expect(guard.state).toBe('elsewhere');
  expect(locks.requests).toBeGreaterThan(1);
  expect(performance.now() - start).toBeLessThan(2000);
});

test('a request refused before it is answered is elsewhere, not a hang', async () => {
  const locks = {
    request: () => Promise.reject(new DOMException('no', 'SecurityError')),
  } as unknown as LockManager;
  const guard = await acquireTab(locks);
  expect(guard.state).toBe('elsewhere');
});
