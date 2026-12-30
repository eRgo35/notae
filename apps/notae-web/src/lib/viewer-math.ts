// The viewer's sizes and a score's versions: PageRenderer.kt's versions and PageLayout.kt's
// resolveLook, rowsFor and rowSize, for CSS pixels and pdf.js canvases.
import type {
  LineFile,
  Overlay,
  VersionChoice,
  Viewer,
  ViewerLayout,
  ViewerNotes,
  ViewerPages,
  ViewerScale,
  ViewerVersion,
} from './core/types';

/** iOS refuses a canvas over about 16.7 M pixels and caps what all canvases hold: a phone gets less. */
export const MOBILE_CANVAS_PIXELS = 5_000_000;
export const DESKTOP_CANVAS_PIXELS = 16_777_216;

/** Windows shorter than this are short (Android's COMPACT_HEIGHT). */
const SHORT_HEIGHT = 480;
/** Windows at least this wide are wide enough for two pages (Android's EXPANDED_WIDTH). */
const EXPANDED_WIDTH = 840;
const POINTS_PER_INCH = 72;
const CSS_PIXELS_PER_INCH = 96;

export function canvasPixels(): number {
  return matchMedia('(pointer: coarse)').matches ? MOBILE_CANVAS_PIXELS : DESKTOP_CANVAS_PIXELS;
}

/** Device pixels for a page shown `cssW`×`cssH` at `dpr`, scaled down so width × height ≤ cap. */
export function canvasSize(
  cssW: number,
  cssH: number,
  dpr: number,
  cap: number,
): { width: number; height: number } {
  let width = Math.max(1, Math.round(cssW * dpr));
  let height = Math.max(1, Math.round(cssH * dpr));
  if (width * height > cap) {
    const k = Math.sqrt(cap / (width * height));
    width = Math.max(1, Math.floor(width * k));
    height = Math.max(1, Math.floor(height * k));
  }
  return { width, height };
}

/** The most pages a version may show, repeats counted: a package's ranges must not fill the memory. */
const MAX_VERSION_PAGES = 10_000;

/**
 * As PageRenderer.kt has them: the versions of [viewer]'s score in a PDF of [pageCount] pages: its own, or with
 * none Chant before the 1-based page where the modern notation starts and Modern from it. None, so the whole score
 * shows with no choice, when there are fewer than two, a version goes past the end of the PDF or over
 * MAX_VERSION_PAGES, or the split is not within pages 2 to the last.
 */
export function scoreVersions(
  pageCount: number,
  viewer: Pick<Viewer, 'versions' | 'modern_from_page'>,
): ViewerVersion[] {
  const { versions, modern_from_page } = viewer;
  if (versions.length > 0) {
    // Before the spans are expanded: one may reach the largest u32, and a version may repeat them without end.
    const valid = versions.every(
      ({ pages }) =>
        pages.every(({ to }) => to <= pageCount) &&
        pages.reduce((sum, { from, to }) => sum + to - from + 1, 0) <= MAX_VERSION_PAGES,
    );
    return valid && versions.length >= 2 ? versions : [];
  }
  if (modern_from_page === null || modern_from_page < 2 || modern_from_page > pageCount) return [];
  return [
    { name: { type: 'Chant' }, pages: [{ from: 1, to: modern_from_page - 1 }] },
    { name: { type: 'Modern' }, pages: [{ from: modern_from_page, to: pageCount }] },
  ];
}

/**
 * The version on screen, by index in [labels], the versions' names: the first with nothing chosen, null (every page)
 * for All pages, else the first of the name chosen, or the first version when the score has no version of that name.
 */
export function shownVersion(labels: string[], choice: VersionChoice | null): number | null {
  if (choice === null) return 0;
  if (choice.type === 'All') return null;
  return Math.max(0, labels.indexOf(choice.name));
}

/**
 * The 0-based pages of the PDF that version [shown] of [versions] shows, in order, every page for null (All pages);
 * null, for the whole score, when the score has no versions.
 */
export function versionPages(
  pageCount: number,
  versions: ViewerVersion[],
  shown: number | null,
): number[] | null {
  if (versions.length === 0) return null;
  const spans = shown === null ? [{ from: 1, to: pageCount }] : (versions[shown]?.pages ?? []);
  return spans.flatMap(({ from, to }) =>
    Array.from({ length: to - from + 1 }, (_, i) => from - 1 + i),
  );
}

/**
 * The native notation drawings version [shown] of a score with [versionCount] versions shows line by line, as the core
 * gives them, less those [without]: that version's, every version's one after another for All pages (null), and the first
 * version's for a score with fewer than two versions; empty for a version without any, which shows its pages
 * (LineSheet.kt's `drawingsOf`).
 */
export function linesFiles(
  notes: ViewerNotes | null,
  versionCount: number,
  shown: number | null,
  without: ReadonlySet<string> = new Set(),
): LineFile[][] {
  const all = notes?.by_version ?? [];
  const kinds = versionCount < 2 ? all.slice(0, 1) : shown === null ? all : [all[shown] ?? []];
  return kinds
    .map((files) => files.filter((file) => !without.has(file.path)))
    .filter((files) => files.length > 0);
}

/** The first page number of the lines of native notation (the core's `FIRST_LINE_PAGE`); a PDF's pages are all before it. */
const FIRST_LINE_PAGE = 200_000_000;
/** The page numbers one drawing's lines may take (the core's `LINES_PER_DRAWING`). */
const LINES_PER_DRAWING = 100_000;

const drawnPages = (overlay: Overlay | null) =>
  (overlay?.pages ?? [])
    .filter(({ strokes, texts }) => strokes.length > 0 || texts.length > 0)
    .map(({ page }) => page);

/** Whether [overlay] has marks on the PDF's pages, and on lines of native notation. */
export function markedOn(overlay: Overlay | null): { pages: boolean; lines: boolean } {
  const pages = drawnPages(overlay);
  return {
    pages: pages.some((page) => page < FIRST_LINE_PAGE),
    lines: pages.some((page) => page >= FIRST_LINE_PAGE),
  };
}

/**
 * The drawing to show of each of [drawings] ([lineWidthFile]). Marks are on the lines of one width, so a score with
 * [marks] on lines stays at the width they were made on, on every screen (LineSheet.kt's `pickLines`).
 */
export function pickLines(
  drawings: LineFile[][],
  px: number,
  zoom: number,
  marks: Overlay | null,
): LineFile[] {
  const pages = drawnPages(marks);
  const isOn = ({ first_page }: LineFile) =>
    pages.some((page) => page >= first_page && page < first_page + LINES_PER_DRAWING);
  const marked = drawings.flat().findLast(isOn)?.width_mm ?? null;
  return drawings.flatMap((files) => {
    const file =
      files.findLast(isOn) ??
      files.find(({ width_mm }) => marked !== null && width_mm === marked) ??
      lineWidthFile(files, px, zoom);
    return file === null ? [] : [file];
  });
}

/** Millimetres in a PDF point, which is 1/72 inch. */
const MM_PER_POINT = 25.4 / 72;
/** How much wider than its width a drawing's page may be before its lines count as not broken. */
const MOST_ACROSS = 1.25;

/**
 * PageLayout.kt's `tooWide`: a drawing whose page ([pageWidthPoints] wide) is over a quarter wider than the width it
 * was drawn for: its lines did not break, and shrunk to the window they would be unreadable. Never an old drawing.
 */
export function tooWide(file: LineFile, pageWidthPoints: number): boolean {
  return file.width_mm !== null && pageWidthPoints * MM_PER_POINT > MOST_ACROSS * file.width_mm;
}

/** Millimetres in a CSS pixel, counted as 1/160 inch like Android's dp. */
const MM_PER_CSS_PIXEL = 25.4 / 160;

/**
 * Of a kind's drawings, narrowest first, the one for a room [px] CSS pixels wide ([lineRoom]) at [zoom]: the widest
 * no wider than the room's millimetres over the zoom, else the narrowest. A file from before widths is the only one.
 */
export function lineWidthFile(files: LineFile[], px: number, zoom: number): LineFile | null {
  const target = (px * MM_PER_CSS_PIXEL) / zoom;
  return (
    files.filter(({ width_mm }) => width_mm !== null && width_mm <= target).at(-1) ??
    files[0] ??
    null
  );
}

/** One UI's side margin, PageLayout.kt's `LINE_MARGIN_DP`: lines of music never come nearer the window's edges. */
const LINE_MARGIN = 24;
/** The side margin in a window under 600 px, a phone held upright, PageLayout.kt's `COMPACT_LINE_MARGIN_DP`. */
const COMPACT_LINE_MARGIN = 8;

/**
 * The notation sizes the View menu steps through, in percent of the printed size, each about a fifth bigger
 * (PageLayout.kt's `NOTATION_SIZES`).
 */
export const NOTATION_SIZES = [25, 30, 37, 45, 55, 65, 80, 95, 115, 140, 170];

/** The notation size until the core gives one: LilyPond's 11 pt lyrics then come out at 16 px, the app's body text. */
export const DEFAULT_NOTATION_SIZE = 65;

/**
 * The room for lines of music in a window [px] CSS pixels wide: its width less [LINE_MARGIN] on each side, or
 * [COMPACT_LINE_MARGIN] under 600 px.
 */
export function lineRoom(px: number): number {
  return Math.max(1, px - 2 * (px < 600 ? COMPACT_LINE_MARGIN : LINE_MARGIN));
}

/** The blank a drawing's page has on each side of its lines, in millimetres (PageLayout.kt's `PAGE_BLANK_MM`). */
const PAGE_BLANK_MM = 3.5;
/** How much over the size chosen a phone may show the notes to fill its width; less than a step, so each step differs. */
const MOST_FILL = 1.1;

/** Chant's lines may reach into the blank beside them, so its pages are never cut there. */
const chant = (file: LineFile) => /(^|\/)chant[^/]*$/.test(file.path);

/**
 * The scale (1 for the printed size) a drawing [file] is shown at for the notation size [zoom] in a window [px] CSS
 * pixels wide: the size, or less, so that its lines fit [lineRoom] (chant: its whole page fits the window). Under
 * 600 px the notes grow up to [MOST_FILL] to fill the room (#217). Null for an old drawing, without a width.
 */
export function lineScale(file: LineFile, px: number, zoom: number): number | null {
  if (file.width_mm === null) return null;
  if (chant(file))
    return Math.min(zoom, (px * MM_PER_CSS_PIXEL) / (file.width_mm + 2 * PAGE_BLANK_MM));
  return Math.min(
    px < 600 ? zoom * MOST_FILL : zoom,
    (lineRoom(px) * MM_PER_CSS_PIXEL) / file.width_mm,
  );
}

/**
 * How wide, in CSS pixels, a page of [file] ([pageWidthPoints] wide, its lines and their margins) is shown at its
 * [lineScale]; it is centred. Null for an old drawing.
 */
export function linePageWidth(
  file: LineFile,
  pageWidthPoints: number,
  px: number,
  zoom: number,
): number | null {
  const scale = lineScale(file, px, zoom);
  return scale === null ? null : (pageWidthPoints * MM_PER_POINT * scale) / MM_PER_CSS_PIXEL;
}

/** How much of each side of that page is blank and may be cut off by a narrower window; none for chant. */
export function lineBlank(file: LineFile, px: number, zoom: number): number {
  return chant(file) ? 0 : (PAGE_BLANK_MM * (lineScale(file, px, zoom) ?? 0)) / MM_PER_CSS_PIXEL;
}

/** The notation size a step [larger] or smaller than [percent], from [NOTATION_SIZES]; null past the end. */
export function notationStep(percent: number, larger: boolean): number | null {
  return (
    (larger
      ? NOTATION_SIZES.find((size) => size > percent)
      : NOTATION_SIZES.findLast((size) => size < percent)) ?? null
  );
}

/** The red, green and blue of a computed CSS colour, `rgb(…)` or `rgba(…)`; black for any other. */
export function rgbOf(css: string): { r: number; g: number; b: number } {
  const [r = 0, g = 0, b = 0] =
    /^rgba?\(([^)]*)\)/
      .exec(css)?.[1]
      ?.split(/[\s,/]+/)
      .map(Number) ?? [];
  return { r, g, b };
}

/**
 * Native notation in the app's colours, in place on RGBA [pixels] drawn on white: each pixel takes the [ink] colour,
 * as opaque as it was dark (255 − luminance), so white goes clear and black is the ink.
 */
export function tint(pixels: Uint8ClampedArray, ink: { r: number; g: number; b: number }): void {
  for (let i = 0; i < pixels.length; i += 4) {
    const luminance = 0.299 * pixels[i]! + 0.587 * pixels[i + 1]! + 0.114 * pixels[i + 2]!;
    const alpha = ((255 - luminance) * pixels[i + 3]!) / 255;
    pixels[i] = ink.r;
    pixels[i + 1] = ink.g;
    pixels[i + 2] = ink.b;
    pixels[i + 3] = alpha;
  }
}

/** How the viewer shows a score: scrolled or turned, two pages side by side, at a scale never `Auto`. */
export type Look = { scroll: boolean; twoPages: boolean; scale: ViewerScale };

/**
 * PageLayout.kt `resolveLook`: each `Auto` as Android has it: two pages in a landscape window at
 * least 840 px wide and not short, else one; on a short window a scroll at fit width, else turned
 * pages at fit page.
 */
export function resolveLook(
  layout: ViewerLayout,
  pages: ViewerPages,
  scale: ViewerScale,
  window: { width: number; height: number },
): Look {
  const short = window.height < SHORT_HEIGHT;
  const landscape = window.width > window.height;
  return {
    scroll: layout === 'Auto' ? short : layout === 'Scroll',
    twoPages:
      pages === 'Auto' ? landscape && window.width >= EXPANDED_WIDTH && !short : pages === 'Two',
    scale: scale.type === 'Auto' ? { type: short ? 'FitWidth' : 'FitPage' } : scale,
  };
}

/** The 0-based pages shown side by side: pairs 1–2, 3–4, … when `twoPages` (an odd last page alone), else one each. */
export function rowsFor(pageCount: number, twoPages: boolean): number[][] {
  const step = twoPages ? 2 : 1;
  const rows: number[][] = [];
  for (let first = 0; first < pageCount; first += step)
    rows.push(Array.from({ length: Math.min(step, pageCount - first) }, (_, i) => first + i));
  return rows;
}

/**
 * CSS size of one page for a ViewerScale in a viewport, for one or two pages side by side (Auto:
 * fit width on a short window, else fit page). A lone last page of two is sized as one of a pair.
 */
export function pageCssSize(
  pagePts: { w: number; h: number },
  viewport: { w: number; h: number },
  scale: ViewerScale,
  pagesSideBySide: 1 | 2,
): { w: number; h: number } {
  const aspect = Math.max(0.01, pagePts.h / Math.max(1, pagePts.w));
  const fitWidth = Math.max(1, viewport.w) / pagesSideBySide;
  let w: number;
  switch (scale.type) {
    case 'FitWidth':
      w = fitWidth;
      break;
    case 'FitHeight':
      w = viewport.h / aspect;
      break;
    case 'Percent':
      w = (pagePts.w / POINTS_PER_INCH) * CSS_PIXELS_PER_INCH * (scale.value / 100);
      break;
    case 'Auto':
      w = viewport.h < SHORT_HEIGHT ? fitWidth : Math.min(fitWidth, viewport.h / aspect);
      break;
    case 'FitPage':
      w = Math.min(fitWidth, viewport.h / aspect);
      break;
  }
  return { w, h: w * aspect };
}
