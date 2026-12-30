import { expect, test } from 'vitest';
import type { PageSpan, VersionName, ViewerVersion } from './core/types';
import {
  canvasSize,
  DEFAULT_NOTATION_SIZE,
  lineBlank,
  linePageWidth,
  lineRoom,
  lineScale,
  linesFiles,
  markedOn,
  pickLines,
  lineWidthFile,
  NOTATION_SIZES,
  notationStep,
  tooWide,
  MOBILE_CANVAS_PIXELS,
  pageCssSize,
  resolveLook,
  rgbOf,
  rowsFor,
  scoreVersions,
  shownVersion,
  tint,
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

test('line by line: each version shows the drawing the core gives it, the first for All pages', () => {
  const c = [{ width_mm: 60, path: 'c-60.pdf', bars: null, first_page: 0 }];
  const m = [{ width_mm: 60, path: 'm-60.pdf', bars: null, first_page: 0 }];
  const both = { by_version: [c, m] };
  expect(linesFiles(both, 3, 0)).toEqual([c]);
  // All pages shows every version's.
  expect(linesFiles(both, 3, null)).toEqual([c, m]);
  expect(linesFiles(both, 3, null, new Set(['c-60.pdf']))).toEqual([m]);
  expect(linesFiles(both, 3, 1)).toEqual([m]);
  // A third version, a scan say, has none.
  expect(linesFiles(both, 3, 2)).toEqual([]);
  expect(linesFiles({ by_version: [m] }, 2, 1)).toEqual([]);
  // Without versions the first stands for the score.
  expect(linesFiles(both, 0, null)).toEqual([c]);
  expect(linesFiles({ by_version: [] }, 0, null)).toEqual([]);
  expect(linesFiles(null, 0, null)).toEqual([]);
});

/** Points for [mm] millimetres. */
const points = (mm: number) => (mm * 72) / 25.4;

test('a drawing over a quarter wider than its width is too wide: its lines did not break', () => {
  const drawn = { width_mm: 120, path: 'm-120.pdf', bars: null, first_page: 0 };
  // Its lines and 3.5 mm on each side.
  expect(tooWide(drawn, points(127))).toBe(false);
  expect(tooWide(drawn, points(150))).toBe(false);
  expect(tooWide(drawn, points(151))).toBe(true);
  expect(tooWide(drawn, points(1470))).toBe(true);
  expect(tooWide({ width_mm: null, path: 'm.pdf', bars: null, first_page: 0 }, points(1470))).toBe(
    false,
  );
});

const six = [60, 75, 90, 110, 165, 270].map((width_mm) => ({
  width_mm,
  path: `m-${width_mm}.pdf`,
  bars: null,
  first_page: 0,
}));
const fourOld = [60, 120, 180, 270].map((width_mm) => ({
  width_mm,
  path: `m-${width_mm}.pdf`,
  bars: null,
  first_page: 0,
}));

test('lines keep a side margin of 8 px on a phone, 24 px from 600 px', () => {
  expect(lineRoom(360)).toBe(344);
  expect(lineRoom(412)).toBe(396);
  expect(lineRoom(599)).toBe(583);
  expect(lineRoom(600)).toBe(552);
  expect(lineRoom(800)).toBe(752);
  expect(lineRoom(1280)).toBe(1232);
  expect(lineRoom(10)).toBe(1);
});

test('the default size picks a drawing whose lyrics are body text, shown at that size', () => {
  expect(DEFAULT_NOTATION_SIZE).toBe(65);
  const zoom = DEFAULT_NOTATION_SIZE / 100;
  const windows = [360, 411, 800, 1280];
  expect(windows.map((w) => lineWidthFile(six, lineRoom(w), zoom)?.width_mm)).toEqual([
    75, 90, 165, 270,
  ]);
  // Until 0.22.1: the widest of four that fit the whole window, filled to it.
  expect(windows.map((w) => lineWidthFile(fourOld, w, 1)?.width_mm)).toEqual([60, 60, 120, 180]);
  for (const w of windows) {
    const file = lineWidthFile(six, lineRoom(w), zoom)!;
    expect(Math.min(lineScale(file, w, zoom)!, zoom)).toBeCloseTo(zoom);
  }
});

test('a drawing is shown at its size, centred, never past the margins', () => {
  const wide = { width_mm: 270, path: 'm-270.pdf', bars: null, first_page: 0 };
  expect((lineScale(wide, 1280, 0.65)! * 270) / 0.15875).toBeCloseTo(1105.5, 0);
  expect(linePageWidth(wide, points(277), 1280, 0.65)).toBeCloseTo((277 * 0.65) / 0.15875, 0);
  // Too big for the room: shrunk until its lines fit it.
  const narrowest = { width_mm: 60, path: 'm-60.pdf', bars: null, first_page: 0 };
  expect(lineScale(narrowest, 360, 1.7)).toBeCloseTo((344 * 0.15875) / 60);
  expect(
    lineScale({ width_mm: null, path: 'm.pdf', bars: null, first_page: 0 }, 360, 0.65),
  ).toBeNull();
  expect(
    linePageWidth(
      { width_mm: null, path: 'm.pdf', bars: null, first_page: 0 },
      points(100),
      360,
      0.65,
    ),
  ).toBeNull();
});

test('on a phone the notes grow to fill the width, only blank past the edges (#217)', () => {
  const shown = (px: number, zoom: number) => {
    const file = lineWidthFile(six, lineRoom(px), zoom)!;
    return { file, scale: lineScale(file, px, zoom)! };
  };
  const { file, scale } = shown(412, 0.65);
  expect((file.width_mm! * scale) / 0.15875).toBeCloseTo(396);
  const page = linePageWidth(file, points(97), 412, 0.65)!;
  expect(page).toBeGreaterThan(412);
  expect(page - 412).toBeLessThan(2 * lineBlank(file, 412, 0.65));
  for (const px of [360, 412]) {
    const scales = NOTATION_SIZES.map((size) => shown(px, size / 100).scale);
    scales.forEach((at, i) => expect(at).toBeLessThanOrEqual((NOTATION_SIZES[i]! / 100) * 1.1001));
    // Each size up to 95 % is larger than the one before.
    for (let i = 1; i < 8; i++) expect(scales[i]!).toBeGreaterThan(scales[i - 1]! + 0.02);
  }
  expect(shown(800, 0.65).scale).toBeCloseTo(0.65);
});

test('a chant page is never cut: its lines may reach its edge', () => {
  const chant = {
    width_mm: 60,
    path: '.notae/notation/abc/chant-60.pdf',
    bars: null,
    first_page: 0,
  };
  expect(lineScale(chant, 412, 0.65)).toBeCloseTo(0.65);
  expect(linePageWidth(chant, points(67), 412, 1.7)).toBeCloseTo(412, 0);
  expect(lineBlank(chant, 412, 1.7)).toBe(0);
});

test('the size steps about a fifth at a time and stops at the ends', () => {
  expect(notationStep(65, true)).toBe(80);
  expect(notationStep(65, false)).toBe(55);
  expect(notationStep(83, true)).toBe(95);
  expect(notationStep(83, false)).toBe(80);
  expect(notationStep(NOTATION_SIZES.at(-1)!, true)).toBeNull();
  expect(notationStep(NOTATION_SIZES[0]!, false)).toBeNull();
  for (let i = 1; i < NOTATION_SIZES.length; i++) {
    const ratio = NOTATION_SIZES[i]! / NOTATION_SIZES[i - 1]!;
    expect(ratio).toBeGreaterThanOrEqual(1.15);
    expect(ratio).toBeLessThanOrEqual(1.3);
  }
});

test('stepping up on a tablet takes narrower drawings; an old library steps through its four', () => {
  const room = lineRoom(1280);
  expect(NOTATION_SIZES.map((p) => lineWidthFile(six, room, p / 100)?.width_mm)).toEqual([
    270, 270, 270, 270, 270, 270, 165, 165, 165, 110, 110,
  ]);
  expect([65, 95, 140].map((p) => lineWidthFile(fourOld, room, p / 100)?.width_mm)).toEqual([
    270, 180, 120,
  ]);
});

test('the drawing that fits: the widest no wider than the window over the zoom, else the narrowest', () => {
  const files = [60, 120, 180, 270].map((width_mm) => ({
    width_mm,
    path: `c-${width_mm}.pdf`,
    bars: null,
    first_page: 0,
  }));
  const pick = (px: number, zoom = 1) => lineWidthFile(files, px, zoom)?.width_mm;
  // A CSS pixel is 1/160 inch: 0.15875 mm.
  expect(pick(375)).toBe(60); // 59.5 mm: none fits, so the narrowest
  expect(pick(378)).toBe(60); // 60.0 mm
  expect(pick(800)).toBe(120);
  expect(pick(1280)).toBe(180);
  expect(pick(1700)).toBe(180); // 269.9 mm
  expect(pick(1701)).toBe(270);
  expect(pick(4000)).toBe(270);
  // Zoomed in, a narrower drawing fills the window, so the notes come out larger.
  expect(pick(1280, 1.5)).toBe(120);
  expect(pick(1280, 3)).toBe(60);
  expect(pick(1280, 10)).toBe(60);
  // Zoomed out, a wider one.
  expect(pick(800, 0.5)).toBe(180);
  // A file from before widths is the only one, whatever the window.
  const old = [{ width_mm: null, path: 'chant.pdf', bars: null, first_page: 0 }];
  expect(lineWidthFile(old, 375, 1)).toBe(old[0]);
  expect(lineWidthFile(old, 4000, 2)).toBe(old[0]);
  expect(lineWidthFile([], 800, 1)).toBeNull();
});

test('tint: white goes clear, black the ink, grey between, clear stays clear', () => {
  const ink = { r: 230, g: 231, b: 234 };
  const pixels = new Uint8ClampedArray([
    ...[255, 255, 255, 255],
    ...[0, 0, 0, 255],
    ...[128, 128, 128, 255],
    ...[255, 0, 0, 255],
    ...[0, 0, 0, 0],
    ...[0, 0, 0, 128],
  ]);
  tint(pixels, ink);
  const px = (i: number) => [...pixels.slice(i * 4, i * 4 + 4)];
  expect(px(0)).toEqual([230, 231, 234, 0]);
  expect(px(1)).toEqual([230, 231, 234, 255]);
  expect(px(2)).toEqual([230, 231, 234, 127]);
  // Red: luminance 0.299 × 255.
  expect(px(3)).toEqual([230, 231, 234, 179]);
  expect(px(4)).toEqual([230, 231, 234, 0]);
  expect(px(5)).toEqual([230, 231, 234, 128]);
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

test('the colours of a computed CSS colour', () => {
  expect(rgbOf('rgb(26, 28, 30)')).toEqual({ r: 26, g: 28, b: 30 });
  expect(rgbOf('rgba(230, 231, 234, 0.5)')).toEqual({ r: 230, g: 231, b: 234 });
  expect(rgbOf('rgb(1 2 3)')).toEqual({ r: 1, g: 2, b: 3 });
  expect(rgbOf('CanvasText')).toEqual({ r: 0, g: 0, b: 0 });
});

test('marks keep the lines at the width they were made on', () => {
  const kind = (name: string, base: number) =>
    [60, 165].map((width_mm) => ({
      width_mm,
      path: `${name}-${width_mm}.pdf`,
      bars: null,
      first_page: base + width_mm * 100_000,
    }));
  const c = kind('chant', 200_000_000);
  const m = kind('modern', 400_000_000);
  const text = { x: 0, y: 0, text: 'p', size: 0.1 };
  const marks = (page: number) => ({
    content_key: 'k',
    pages: [{ page, strokes: [], texts: [text] }],
  });
  expect(pickLines([c, m], 360, 1, null)).toEqual([c[0], m[0]]);
  expect(pickLines([c, m], 360, 1, marks(216_500_001))).toEqual([c[1], m[1]]);
  expect(pickLines([c, m], 360, 1, marks(0))).toEqual([c[0], m[0]]);
  expect(markedOn(marks(0))).toEqual({ pages: true, lines: false });
  expect(markedOn(marks(216_500_001))).toEqual({ pages: false, lines: true });
  expect(markedOn(null)).toEqual({ pages: false, lines: false });
});
