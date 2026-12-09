// pdf.js on the main thread: the core cannot read PDFs on the web, so the browser reads a score's
// text and draws its first page. Fonts, cMaps and wasm come from /pdfjs/ (scripts/copy-pdfjs-assets.mjs).
import { getDocument, GlobalWorkerOptions, type PDFDocumentProxy } from 'pdfjs-dist';
import workerUrl from 'pdfjs-dist/build/pdf.worker.min.mjs?url';

/** The core's `thumbnails::THUMBNAIL_WIDTH_PX`. */
export const THUMBNAIL_WIDTH_PX = 400;

const OPTIONS = {
  standardFontDataUrl: '/pdfjs/standard_fonts/',
  cMapUrl: '/pdfjs/cmaps/',
  wasmUrl: '/pdfjs/wasm/',
};

export function setupPdfjs(): void {
  GlobalWorkerOptions.workerSrc = workerUrl;
}

/** Opens the PDF bytes [data]. */
export function openPdf(data: Uint8Array): Promise<PDFDocumentProxy> {
  return getDocument({ ...OPTIONS, data }).promise;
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

/** The text layer: each page's items joined by spaces, the pages by new lines (SafLibrary.extractTextLayer). */
export async function pageText(doc: PDFDocumentProxy): Promise<string> {
  const pages: string[] = [];
  for (let number = 1; number <= doc.numPages; number++) {
    const page = await doc.getPage(number);
    const content = await page.getTextContent();
    pages.push(content.items.map((item) => ('str' in item ? item.str : '')).join(' '));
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
    await page.render({ canvas, viewport, background: 'white' }).promise;
    const blob = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, 'image/png'));
    if (blob === null) throw new Error('cannot encode the thumbnail');
    return new Uint8Array(await blob.arrayBuffer());
  } finally {
    page.cleanup();
  }
}
