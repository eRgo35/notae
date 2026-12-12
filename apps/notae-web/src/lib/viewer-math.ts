// The viewer's sizes and page sets: PageRenderer.kt's notationPages and PageLayout.kt's
// resolveLook, rowsFor and rowSize, for CSS pixels and pdf.js canvases.
import type {
  PageSpan,
  Viewer,
  ViewerLayout,
  ViewerNotation,
  ViewerPages,
  ViewerScale,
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

/** The most pages a page set may show, repeats counted: a package's ranges must not fill the memory. */
const MAX_SET_PAGES = 10_000;

/**
 * PageRenderer.kt `notationPages`: the 0-based pages of the PDF that [viewer]'s score shows in [notation], in order:
 * those of its page sets, or with no sets the chant before the 1-based page where the modern notation starts and the
 * modern from it; All is every page. Null, so the whole score shows with no choice, when it has neither, a set goes
 * past the end of the PDF or over MAX_SET_PAGES, or the split is not within pages 2 to the last.
 */
export function notationPages(
  pageCount: number,
  viewer: Pick<Viewer, 'modern_from_page' | 'chant_pages' | 'modern_pages'>,
  notation: ViewerNotation,
): number[] | null {
  const { chant_pages, modern_pages, modern_from_page } = viewer;
  let chant: PageSpan[];
  let modern: PageSpan[];
  if (chant_pages !== null && modern_pages !== null) {
    // Before the spans are expanded: one may reach the largest u32, and a set may repeat them without end.
    const valid = [chant_pages, modern_pages].every(
      (set) =>
        set.every(({ to }) => to <= pageCount) &&
        set.reduce((sum, { from, to }) => sum + to - from + 1, 0) <= MAX_SET_PAGES,
    );
    if (!valid) return null;
    chant = chant_pages;
    modern = modern_pages;
  } else {
    if (modern_from_page === null || modern_from_page < 2 || modern_from_page > pageCount)
      return null;
    chant = [{ from: 1, to: modern_from_page - 1 }];
    modern = [{ from: modern_from_page, to: pageCount }];
  }
  const shown = { Chant: chant, Modern: modern, All: [{ from: 1, to: pageCount }] }[notation];
  return shown.flatMap(({ from, to }) =>
    Array.from({ length: to - from + 1 }, (_, i) => from - 1 + i),
  );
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
