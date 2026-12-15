import { expect, test } from 'vitest';
import golden from './golden-library.json';
import { reuseRows } from './client';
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
