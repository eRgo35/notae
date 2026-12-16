// pdf.js on the main thread: the core cannot read PDFs on the web, so the browser reads a score's
// text and draws its first page. Fonts, cMaps and wasm come from /pdfjs/ (scripts/copy-pdfjs-assets.mjs). pdf.js
// itself is loaded the first time it is needed, so it is not in the app's first load (#166).
import type { PDFDocumentProxy } from 'pdfjs-dist';
import workerUrl from 'pdfjs-dist/build/pdf.worker.min.mjs?url';

/** The core's `thumbnails::THUMBNAIL_WIDTH_PX`. */
export const THUMBNAIL_WIDTH_PX = 400;

const OPTIONS = {
  standardFontDataUrl: '/pdfjs/standard_fonts/',
  cMapUrl: '/pdfjs/cmaps/',
  wasmUrl: '/pdfjs/wasm/',
};

let pdfjs: Promise<typeof import('pdfjs-dist')> | null = null;

/** pdf.js, set up; loaded once, and again after a load that failed (offline, say). */
function loadPdfjs(): Promise<typeof import('pdfjs-dist')> {
  pdfjs ??= import('pdfjs-dist').then(
    (module) => {
      module.GlobalWorkerOptions.workerSrc = workerUrl;
      return module;
    },
    (error: unknown) => {
      pdfjs = null;
      throw error;
    },
  );
  return pdfjs;
}

/** Loads pdf.js once the page is idle, so the first score opened does not wait for it. */
export function warmPdfjs(): void {
  const idle =
    typeof requestIdleCallback === 'function'
      ? requestIdleCallback
      : (run: () => void) => setTimeout(run, 500);
  idle(() => void loadPdfjs().catch(() => {}));
}

/** Opens the PDF bytes [data]. */
export async function openPdf(data: Uint8Array): Promise<PDFDocumentProxy> {
  const { getDocument } = await loadPdfjs();
  const task = getDocument({ ...OPTIONS, data });
  try {
    return await task.promise;
  } catch (error) {
    // A PDF that does not open (broken, or with a password) would keep its pdf.js worker.
    void task.destroy().catch(() => {});
    throw error;
  }
}

/** The score at [relativePath] in the library's generation folder [dir], read from OPFS. */
export async function scoreFile(dir: string, relativePath: string): Promise<File> {
  let folder = await (await navigator.storage.getDirectory()).getDirectoryHandle('notae-library');
  const parts = [dir, ...relativePath.split('/')];
  const name = parts.pop() ?? '';
  for (const part of parts) folder = await folder.getDirectoryHandle(part);
  return (await folder.getFileHandle(name)).getFile();
}

/** Opens the score at [relativePath] in the library's generation folder [dir]. */
export async function openScore(dir: string, relativePath: string): Promise<PDFDocumentProxy> {
  const file = await scoreFile(dir, relativePath);
  return openPdf(new Uint8Array(await file.arrayBuffer()));
}

/** How many pages are asked for at once. */
const SIZES_AT_ONCE = 100;

/**
 * Each page's size in PDF points (1/72 inch), as shown: turned by its /Rotate. Asked for in groups: for the 500 lines of
 * a long notation file that is several times faster than one after the other, and a very long PDF does not flood pdf.js.
 */
export async function pageSizes(doc: PDFDocumentProxy): Promise<{ w: number; h: number }[]> {
  const sizes: { w: number; h: number }[] = [];
  while (sizes.length < doc.numPages) {
    const from = sizes.length + 1;
    const group = Array.from(
      { length: Math.min(SIZES_AT_ONCE, doc.numPages - sizes.length) },
      async (_, index) => {
        const viewport = (await doc.getPage(from + index)).getViewport({ scale: 1 });
        return { w: viewport.width, h: viewport.height };
      },
    );
    sizes.push(...(await Promise.all(group)));
  }
  return sizes;
}

/** The text layer: each page's items joined by spaces, the pages by new lines (SafLibrary.extractTextLayer). */
export async function pageText(doc: PDFDocumentProxy): Promise<string> {
  const pages: string[] = [];
  for (let number = 1; number <= doc.numPages; number++) {
    const page = await doc.getPage(number);
    const content = await page.getTextContent();
    const texts = content.items.map((item) => ('str' in item ? item.str : ''));
    pages.push(texts.filter((text) => text !== '').join(' '));
    page.cleanup();
  }
  return pages.join('\n');
}

/** Page 1 as a [widthPx]-wide PNG on white (SafLibrary.renderFirstPage). */
export async function firstPagePng(
  doc: PDFDocumentProxy,
  widthPx = THUMBNAIL_WIDTH_PX,
): Promise<Uint8Array> {
  const page = await doc.getPage(1);
  try {
    const unscaled = page.getViewport({ scale: 1 });
    const viewport = page.getViewport({ scale: widthPx / Math.max(1, unscaled.width) });
    const canvas = document.createElement('canvas');
    canvas.width = widthPx;
    canvas.height = Math.max(1, Math.round(viewport.height));
    let blob: Blob | null;
    try {
      await page.render({ canvas, viewport, background: 'white' }).promise;
      blob = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, 'image/png'));
    } finally {
      // Its memory goes back at once: iOS caps what all canvases may hold.
      canvas.width = 0;
      canvas.height = 0;
    }
    if (blob === null) throw new Error('cannot encode the thumbnail');
    return new Uint8Array(await blob.arrayBuffer());
  } finally {
    page.cleanup();
  }
}
