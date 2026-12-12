import { expect, test } from 'vitest';
import type { PageSpan } from './core/types';
import {
  canvasSize,
  MOBILE_CANVAS_PIXELS,
  notationPages,
  pageCssSize,
  resolveLook,
  rowsFor,
} from './viewer-math';

const A4 = { w: 595, h: 842 };

test('canvas stays under the mobile cap', () => {
  const s = canvasSize(1200, 1700, 3, MOBILE_CANVAS_PIXELS);
  expect(s.width * s.height).toBeLessThanOrEqual(5_000_000);
  expect(s.width / s.height).toBeCloseTo(1200 / 1700, 2);
});

test('canvas uses the full dpr when it fits', () =>
  expect(canvasSize(400, 600, 2, MOBILE_CANVAS_PIXELS)).toEqual({ width: 800, height: 1200 }));

// The tests from here to the page-set limit mirror PageRangeTest.kt, on a PDF of six pages.
const PAGES = 6;
const NOTATIONS = ['Chant', 'Modern', 'All'] as const;
const span = (from: number, to: number): PageSpan => ({ from, to });
const split = (modern_from_page: number | null) => ({
  modern_from_page,
  chant_pages: null,
  modern_pages: null,
});
/** A score with the given page sets, and a split they win over. */
const sets = (chant_pages: PageSpan[], modern_pages: PageSpan[]) => ({
  modern_from_page: 2,
  chant_pages,
  modern_pages,
});

test('chant shows the pages before the split', () =>
  expect(notationPages(PAGES, split(3), 'Chant')).toEqual([0, 1]));

test('modern shows the pages from the split', () =>
  expect(notationPages(PAGES, split(3), 'Modern')).toEqual([2, 3, 4, 5]));

test('All shows the whole PDF', () =>
  expect(notationPages(PAGES, split(3), 'All')).toEqual([0, 1, 2, 3, 4, 5]));

test('an invalid split gives the whole score, with no choice', () => {
  for (const from of [null, 1, 7])
    for (const notation of NOTATIONS)
      expect(notationPages(PAGES, split(from), notation), `${from} ${notation}`).toBeNull();
  expect(notationPages(PAGES, split(6), 'Modern')).toEqual([5]);
  expect(notationPages(PAGES, split(2), 'Chant')).toEqual([0]);
});

test('overlapping page sets win over the split and share pages', () => {
  const viewer = sets([span(1, 2), span(5, 5)], [span(2, 3), span(5, 6)]);
  expect(notationPages(PAGES, viewer, 'Chant')).toEqual([0, 1, 4]);
  expect(notationPages(PAGES, viewer, 'Modern')).toEqual([1, 2, 4, 5]);
});

test('pages show in the order of the ranges, repeats kept', () =>
  expect(
    notationPages(PAGES, sets([span(5, 6), span(1, 1), span(5, 5)], [span(1, 6)]), 'Chant'),
  ).toEqual([4, 5, 0, 4]));

test('All shows the whole PDF of a score with page sets and no split', () =>
  expect(
    notationPages(PAGES, { ...sets([span(3, 3)], [span(5, 5)]), modern_from_page: null }, 'All'),
  ).toEqual([0, 1, 2, 3, 4, 5]));

test('a page set past the end gives the whole score', () => {
  const valid = [span(1, 2)];
  for (const past of [[span(3, 7)], [span(1, 1), span(7, 4_294_967_295)]])
    for (const notation of NOTATIONS) {
      expect(notationPages(PAGES, sets(past, valid), notation)).toBeNull();
      expect(notationPages(PAGES, sets(valid, past), notation)).toBeNull();
    }
});

test('a page set over the limit gives the whole score', () => {
  const valid = [span(1, 2)];
  // Each range is within the PDF; only their number is too large.
  for (const long of [Array(10_001).fill(span(1, 1)), Array(1_000_000).fill(span(1, 6))])
    for (const notation of NOTATIONS) {
      expect(notationPages(PAGES, sets(long, valid), notation)).toBeNull();
      expect(notationPages(PAGES, sets(valid, long), notation)).toBeNull();
    }
});

test('a page set at the limit shows', () => {
  const longest = Array(2_000).fill(span(2, 6));
  expect(notationPages(PAGES, sets(longest, longest), 'Chant')).toHaveLength(10_000);
  expect(notationPages(PAGES, sets(longest, longest), 'Modern')).toHaveLength(10_000);
});

test('fit width of two pages halves the width', () =>
  expect(pageCssSize(A4, { w: 1000, h: 800 }, { type: 'FitWidth' }, 2).w).toBe(500));

test('fit page keeps the page inside the viewport', () => {
  const s = pageCssSize(A4, { w: 1000, h: 800 }, { type: 'FitPage' }, 1);
  expect(s.h).toBeCloseTo(800);
  expect(s.w).toBeCloseTo((800 * 595) / 842);
  const narrow = pageCssSize(A4, { w: 375, h: 700 }, { type: 'FitPage' }, 1);
  expect(narrow.w).toBeCloseTo(375);
});

test('fit height fills the height', () =>
  expect(pageCssSize(A4, { w: 300, h: 800 }, { type: 'FitHeight' }, 1).h).toBeCloseTo(800));

test('a percentage is of the printed size at 96 CSS pixels an inch', () =>
  expect(pageCssSize(A4, { w: 300, h: 300 }, { type: 'Percent', value: 150 }, 1).w).toBeCloseTo(
    (595 / 72) * 96 * 1.5,
  ));

test('Auto fits the width on a short window, else the page', () => {
  expect(pageCssSize(A4, { w: 800, h: 400 }, { type: 'Auto' }, 1).w).toBeCloseTo(800);
  expect(pageCssSize(A4, { w: 1000, h: 800 }, { type: 'Auto' }, 1).h).toBeCloseTo(800);
});

test('Auto looks as on Android', () => {
  const auto = { type: 'Auto' } as const;
  expect(resolveLook('Auto', 'Auto', auto, { width: 1280, height: 800 })).toEqual({
    scroll: false,
    twoPages: true,
    scale: { type: 'FitPage' },
  });
  expect(resolveLook('Auto', 'Auto', auto, { width: 800, height: 1280 })).toEqual({
    scroll: false,
    twoPages: false,
    scale: { type: 'FitPage' },
  });
  // A phone on its side: short, so a scroll of one page at fit width.
  expect(resolveLook('Auto', 'Auto', auto, { width: 900, height: 400 })).toEqual({
    scroll: true,
    twoPages: false,
    scale: { type: 'FitWidth' },
  });
  expect(
    resolveLook('Scroll', 'Two', { type: 'Percent', value: 75 }, { width: 375, height: 700 }),
  ).toEqual({ scroll: true, twoPages: true, scale: { type: 'Percent', value: 75 } });
});

test('rows pair pages, the odd last one alone', () => {
  expect(rowsFor(5, true)).toEqual([[0, 1], [2, 3], [4]]);
  expect(rowsFor(2, false)).toEqual([[0], [1]]);
});
