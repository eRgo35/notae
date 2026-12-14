import { expect, test } from 'vitest';
import type { PageSpan, VersionName, ViewerVersion } from './core/types';
import {
  canvasSize,
  linesFile,
  MOBILE_CANVAS_PIXELS,
  pageCssSize,
  resolveLook,
  rowsFor,
  scoreVersions,
  shownVersion,
  versionPages,
} from './viewer-math';

const A4 = { w: 595, h: 842 };

test('canvas stays under the mobile cap', () => {
  const s = canvasSize(1200, 1700, 3, MOBILE_CANVAS_PIXELS);
  expect(s.width * s.height).toBeLessThanOrEqual(5_000_000);
  expect(s.width / s.height).toBeCloseTo(1200 / 1700, 2);
});

test('canvas uses the full dpr when it fits', () =>
  expect(canvasSize(400, 600, 2, MOBILE_CANVAS_PIXELS)).toEqual({ width: 800, height: 1200 }));

// The tests from here to the version limit mirror PageRangeTest.kt, on a PDF of six pages.
const PAGES = 6;
const span = (from: number, to: number): PageSpan => ({ from, to });
const CHANT = { type: 'Chant' } as const;
const MODERN = { type: 'Modern' } as const;
const named = (name: string) => ({ type: 'Named', name }) as const;
const version = (name: VersionName, ...pages: PageSpan[]): ViewerVersion => ({ name, pages });
const split = (modern_from_page: number | null) => ({ modern_from_page, versions: [] });
/** A score with the given versions, and a split they win over. */
const withVersions = (...versions: ViewerVersion[]) => ({ modern_from_page: 2, versions });
const ALL = { type: 'All' } as const;
const choose = (name: string) => ({ type: 'Named', name }) as const;

test('a split gives Chant before it and Modern from it', () =>
  expect(scoreVersions(PAGES, split(3))).toEqual([
    version(CHANT, span(1, 2)),
    version(MODERN, span(3, 6)),
  ]));

test('a split within pages 2 to the last only', () => {
  for (const from of [null, 1, 7]) expect(scoreVersions(PAGES, split(from)), `${from}`).toEqual([]);
  expect(scoreVersions(PAGES, split(6))).toEqual([
    version(CHANT, span(1, 5)),
    version(MODERN, span(6, 6)),
  ]);
  expect(scoreVersions(PAGES, split(2))).toEqual([
    version(CHANT, span(1, 1)),
    version(MODERN, span(2, 6)),
  ]);
});

test('versions win over the split, in their order', () => {
  const versions = [
    version(named('Skan'), span(4, 6)),
    version(named('Cyfrowa'), span(1, 3)),
    version(named('Inna'), span(2, 2)),
  ];
  expect(scoreVersions(PAGES, withVersions(...versions))).toEqual(versions);
});

test('fewer than two versions is none', () => {
  expect(scoreVersions(PAGES, withVersions(version(named('Only'), span(1, 6))))).toEqual([]);
  expect(scoreVersions(PAGES, { modern_from_page: null, versions: [] })).toEqual([]);
});

test('a version past the end makes the versions invalid', () => {
  const valid = version(named('A'), span(1, 2));
  for (const past of [[span(3, 7)], [span(1, 1), span(7, 4_294_967_295)]]) {
    const bad = version(named('B'), ...past);
    expect(scoreVersions(PAGES, withVersions(valid, bad))).toEqual([]);
    expect(scoreVersions(PAGES, withVersions(bad, valid))).toEqual([]);
  }
});

test('a version over the limit makes the versions invalid', () => {
  const valid = version(named('A'), span(1, 2));
  // Each range is within the PDF; only their number is too large.
  for (const long of [Array(10_001).fill(span(1, 1)), Array(1_000_000).fill(span(1, 6))]) {
    const bad: ViewerVersion = { name: named('B'), pages: long };
    expect(scoreVersions(PAGES, withVersions(valid, bad))).toEqual([]);
    expect(scoreVersions(PAGES, withVersions(bad, valid))).toEqual([]);
  }
});

test('a version at the limit shows', () => {
  const longest = Array(2_000).fill(span(2, 6));
  const versions = withVersions(version(CHANT, ...longest), version(MODERN, ...longest));
  expect(scoreVersions(PAGES, versions)).toHaveLength(2);
  expect(versionPages(PAGES, scoreVersions(PAGES, versions), 1)).toHaveLength(10_000);
});

test('a version shows its pages in the order of the ranges, repeats kept', () => {
  const versions = scoreVersions(
    PAGES,
    withVersions(version(CHANT, span(5, 6), span(1, 1), span(5, 5)), version(MODERN, span(1, 6))),
  );
  expect(versionPages(PAGES, versions, 0)).toEqual([4, 5, 0, 4]);
  expect(versionPages(PAGES, versions, 1)).toEqual([0, 1, 2, 3, 4, 5]);
});

test('All pages is the whole PDF, and no versions the whole score', () => {
  const versions = scoreVersions(
    PAGES,
    withVersions(version(CHANT, span(3, 3)), version(MODERN, span(5, 5))),
  );
  expect(versionPages(PAGES, versions, null)).toEqual([0, 1, 2, 3, 4, 5]);
  expect(versionPages(PAGES, [], null)).toBeNull();
  expect(versionPages(PAGES, [], 0)).toBeNull();
});

test('the version shown: the first, every page, or the first of the name chosen', () => {
  const labels = ['Cyfrowa', 'Skan', 'Skan'];
  expect(shownVersion(labels, null)).toBe(0);
  expect(shownVersion(labels, ALL)).toBeNull();
  expect(shownVersion(labels, choose('Skan'))).toBe(1);
  expect(shownVersion(labels, choose('Cyfrowa'))).toBe(0);
  // A name this score does not have opens its first version.
  expect(shownVersion(labels, choose('Chorał'))).toBe(0);
});

test('line by line: the first version and All pages show the chant, the others the modern', () => {
  const both = { chant: 'c.pdf', modern: 'm.pdf' };
  expect(linesFile(both, 3, 0)).toBe('c.pdf');
  expect(linesFile(both, 3, null)).toBe('c.pdf');
  expect(linesFile(both, 3, 1)).toBe('m.pdf');
  expect(linesFile(both, 3, 2)).toBe('m.pdf');
  // With one file, every version shows it.
  for (const shown of [0, 1, null]) {
    expect(linesFile({ chant: null, modern: 'm.pdf' }, 2, shown)).toBe('m.pdf');
    expect(linesFile({ chant: 'c.pdf', modern: null }, 2, shown)).toBe('c.pdf');
  }
  // Fewer than two versions: the chant, else the modern.
  expect(linesFile(both, 0, null)).toBe('c.pdf');
  expect(linesFile({ chant: null, modern: 'm.pdf' }, 0, null)).toBe('m.pdf');
  expect(linesFile({ chant: null, modern: null }, 2, 1)).toBeNull();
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
