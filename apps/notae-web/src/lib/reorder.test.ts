import { expect, test } from 'vitest';
import { nearestSlot, shownAt } from './reorder';

/** Five tiles in rows of three, 100 × 150 with a gap of 10. */
const slots = [0, 1, 2, 3, 4].map((i) => ({
  left: (i % 3) * 110,
  top: Math.floor(i / 3) * 160,
  width: 100,
  height: 150,
}));
const size = { width: 100, height: 150 };

test('a tile is over the slot its middle is nearest to, across rows', () => {
  expect(nearestSlot(slots, { left: 0, top: 0 }, size)).toBe(0);
  expect(nearestSlot(slots, { left: 60, top: 10 }, size)).toBe(1);
  expect(nearestSlot(slots, { left: 100, top: 130 }, size)).toBe(4);
});

test('a tile past the grid is over its nearest slot', () => {
  expect(nearestSlot(slots, { left: -500, top: -500 }, size)).toBe(0);
  expect(nearestSlot(slots, { left: 900, top: 900 }, size)).toBe(4);
});

test('the tiles between the old and the new place make room, the others stay', () => {
  expect([0, 1, 2, 3, 4].map((i) => shownAt(i, 1, 3))).toEqual([0, 3, 1, 2, 4]);
  expect([0, 1, 2, 3, 4].map((i) => shownAt(i, 3, 0))).toEqual([1, 2, 3, 0, 4]);
  expect([0, 1, 2, 3, 4].map((i) => shownAt(i, 2, 2))).toEqual([0, 1, 2, 3, 4]);
});
