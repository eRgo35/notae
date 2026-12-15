import { expect, test } from 'vitest';
import { dropIndex } from './reorder';

test('a row dropped where it started keeps its index', () => {
  expect(dropIndex(2, 0, 48, 5)).toBe(2);
});

test('a drag moves by whole rows, rounded', () => {
  expect(dropIndex(2, 50, 48, 5)).toBe(3);
  expect(dropIndex(2, -30, 48, 5)).toBe(1);
  expect(dropIndex(2, 20, 48, 5)).toBe(2);
});

test('a row with no height does not move', () => {
  expect(dropIndex(2, 50, 0, 5)).toBe(2);
  expect(dropIndex(2, 50, -1, 5)).toBe(2);
});

test('the index stays inside the list', () => {
  expect(dropIndex(0, -500, 48, 5)).toBe(0);
  expect(dropIndex(4, 500, 48, 5)).toBe(4);
});
