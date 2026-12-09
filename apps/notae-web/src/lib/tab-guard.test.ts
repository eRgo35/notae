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
