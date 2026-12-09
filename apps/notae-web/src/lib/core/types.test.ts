import { expect, test } from 'vitest';
import golden from './golden-library.json';
import { ROW_KEYS, SNAPSHOT_KEYS } from './types';

test('the golden snapshot has exactly the keys the UI types name', () => {
  expect(Object.keys(golden).sort()).toEqual([...SNAPSHOT_KEYS].sort());
  expect(Object.keys(golden.rows[0]!).sort()).toEqual([...ROW_KEYS].sort());
  expect(golden.screen).toEqual({ type: 'Library' });
});
