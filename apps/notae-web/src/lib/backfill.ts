// Fills in what a scan on the web leaves out: the core cannot read PDFs here, so after a scan the
// main thread reads each score's text and draws its thumbnail with pdf.js and hands them to the core.
import type { PDFDocumentProxy } from 'pdfjs-dist';
import type { Backfill } from './core/types';
import { firstPagePng, pageText } from './pdf';

export type BackfillDeps = {
  /** A file in the library folder; null when there is none. */
  readFile(path: string): Promise<Uint8Array | null>;
  /** Opens the score at the library-relative [path]. */
  open(path: string): Promise<PDFDocumentProxy>;
  storeTexts(t: [string, string][]): void;
  storeThumbnail(key: string, png: Uint8Array): void;
  /** Keys attempted, whether or not that worked: they are not tried again. */
  tried(keys: string[]): void;
  /** True while the back-fill should wait: a score is open, or the library is changing. */
  paused(): boolean;
};

/** Texts go to the core this many at a time. */
const TEXT_BATCH = 10;
/** How long to wait before asking paused() again. */
const PAUSE_MS = 250;

/** Resolves when the browser is idle (soon in any case). */
function idle(): Promise<void> {
  return new Promise((resolve) => {
    if (typeof requestIdleCallback === 'function')
      requestIdleCallback(() => resolve(), { timeout: 1000 });
    else setTimeout(resolve, 0);
  });
}

/** Resolves once idle and not paused, or at once when [signal] aborts. */
async function whenFree(deps: BackfillDeps, signal: AbortSignal): Promise<void> {
  for (;;) {
    await idle();
    if (signal.aborted || !deps.paused()) return;
    await new Promise((resolve) => setTimeout(resolve, PAUSE_MS));
  }
}

/**
 * Works through `items` one at a time in idle time: a thumbnail from `.notae/thumbnails/<key>.png` when present, else
 * pdf.js; text from pdf.js; texts sent in batches of 10; every attempted key reported as tried (also on failure).
 * Waits while `paused()`.
 */
export async function runBackfill(
  items: Backfill[],
  deps: BackfillDeps,
  signal: AbortSignal,
): Promise<void> {
  let texts: [string, string][] = [];
  let tried: string[] = [];
  const start = performance.now();
  // A key is reported tried only with its text, so a closed tab never leaves a text untried and unstored.
  const flush = () => {
    if (texts.length > 0) deps.storeTexts(texts);
    if (tried.length > 0) deps.tried(tried);
    texts = [];
    tried = [];
  };
  try {
    for (const item of items) {
      await whenFree(deps, signal);
      if (signal.aborted) return;
      const key = item.note_key;
      let doc: PDFDocumentProxy | null = null;
      try {
        if (item.needs_thumbnail) {
          let png = await deps.readFile(`.notae/thumbnails/${key}.png`);
          if (png === null) {
            doc = await deps.open(item.relative_path);
            png = await firstPagePng(doc);
          }
          if (!signal.aborted) deps.storeThumbnail(key, png);
        }
        if (item.needs_text) {
          doc ??= await deps.open(item.relative_path);
          texts.push([key, await pageText(doc)]);
        }
      } catch (error) {
        // Stopped because the library changed: not a failure of this score.
        if (signal.aborted) return;
        console.warn('notae: cannot complete', item.relative_path, error);
        // Gone with a library replaced meanwhile: the next library's list asks for it again if need be.
        if (error instanceof DOMException && error.name === 'NotFoundError') continue;
      } finally {
        void doc?.loadingTask.destroy().catch(() => {});
      }
      if (signal.aborted) return;
      tried.push(key);
      if (texts.length >= TEXT_BATCH) flush();
    }
  } finally {
    // Texts are keyed by content, so they hold for the next library too.
    flush();
    performance.measure('notae:backfill', { start });
  }
}
