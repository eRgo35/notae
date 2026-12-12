import { expect, test } from 'vitest';
import {
  canvasSize,
  MOBILE_CANVAS_PIXELS,
  notationRange,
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

test('notation ranges as on Android', () => {
  expect(notationRange(5, 3, 'Chant')).toEqual({ first: 0, count: 2 });
  expect(notationRange(5, 3, 'Modern')).toEqual({ first: 2, count: 3 });
  expect(notationRange(5, 3, 'All')).toEqual({ first: 0, count: 5 });
  expect(notationRange(5, 1, 'Chant')).toBeNull();
  expect(notationRange(5, 6, 'Modern')).toBeNull();
  expect(notationRange(5, null, 'Chant')).toBeNull();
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
