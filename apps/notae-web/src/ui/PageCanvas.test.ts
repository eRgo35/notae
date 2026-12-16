import type { PDFDocumentProxy } from 'pdfjs-dist';
import { mount, unmount } from 'svelte';
import { afterEach, expect, test } from 'vitest';
import { canvasPixels, canvasSize } from '../lib/viewer-math';
import PageCanvas from './PageCanvas.svelte';

let shown: ReturnType<typeof mount> | null = null;

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
});

/** A one-page document 600×800 points whose renders are recorded, each finishing when [finish] says. */
function fakeDoc(
  widths: number[],
  finish: Promise<void>[],
  canvases: HTMLCanvasElement[] = [],
): PDFDocumentProxy {
  const viewport = (scale: number) => ({ width: 600 * scale, height: 800 * scale });
  const page = {
    getViewport: ({ scale }: { scale: number }) => viewport(scale),
    render: ({
      viewport: v,
      canvas,
    }: {
      viewport: { width: number };
      canvas: HTMLCanvasElement;
    }) => {
      widths.push(Math.round(v.width));
      canvases.push(canvas);
      return { promise: finish[widths.length - 1] ?? Promise.resolve(), cancel: () => {} };
    },
    cleanup: () => {},
  };
  return { getPage: async () => page } as unknown as PDFDocumentProxy;
}

const until = async (check: () => boolean) => {
  for (let i = 0; i < 100 && !check(); i++) await new Promise((r) => setTimeout(r, 10));
};

test('page_draws_a_quick_preview_then_the_sharp_page', async () => {
  const widths: number[] = [];
  let sharp = () => {};
  const finish = [Promise.resolve(), new Promise<void>((resolve) => (sharp = resolve))];
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(PageCanvas, {
    target,
    props: { doc: fakeDoc(widths, finish), number: 1, w: 600, h: 800, label: 'page' },
  });
  const full = canvasSize(600, 800, devicePixelRatio, canvasPixels()).width;
  const canvas = target.querySelector('canvas');
  await until(() => widths.length === 2);
  expect(widths).toHaveLength(2);
  expect(widths[0]).toBeLessThan(full);
  expect(widths[1]).toBe(full);
  // The preview is on screen while the sharp page draws.
  expect(canvas?.width).toBe(full);
  sharp();
  await new Promise((r) => setTimeout(r, 50));
  expect(canvas?.width).toBe(full);
});

test('big_page_holds_one_full_size_canvas', async () => {
  // iOS caps what all canvases may hold: the sharp page is drawn on the page's own canvas, not on a copy.
  const widths: number[] = [];
  const canvases: HTMLCanvasElement[] = [];
  let sharp = () => {};
  const finish = [Promise.resolve(), new Promise<void>((resolve) => (sharp = resolve))];
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(PageCanvas, {
    target,
    props: { doc: fakeDoc(widths, finish, canvases), number: 1, w: 600, h: 800, label: 'page' },
  });
  await until(() => widths.length === 2);
  const [preview, page] = canvases;
  expect(target.contains(page!)).toBe(true);
  expect(target.contains(preview!)).toBe(true);
  // The preview, a quarter of the pixels, covers the page while the sharp page draws under it.
  expect(preview!.width * 2).toBeLessThanOrEqual(page!.width + 1);
  expect(preview!.width).toBeGreaterThan(0);
  sharp();
  await until(() => preview!.width === 0);
  expect(preview!.width).toBe(0);
  // pdf.js draws on an opaque canvas, which shows black at no size: the cover goes.
  expect(getComputedStyle(preview!).display).toBe('none');
  expect(page!.width).toBe(canvasSize(600, 800, devicePixelRatio, canvasPixels()).width);
});

test('a sharp render that fails takes the preview cover away', async () => {
  const widths: number[] = [];
  const canvases: HTMLCanvasElement[] = [];
  let fail: (error: Error) => void = () => {};
  const finish = [Promise.resolve(), new Promise<void>((_, reject) => (fail = reject))];
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(PageCanvas, {
    target,
    props: { doc: fakeDoc(widths, finish, canvases), number: 1, w: 600, h: 800, label: 'page' },
  });
  await until(() => widths.length === 2);
  const [preview] = canvases;
  expect(preview!.width).toBeGreaterThan(0);
  fail(new Error('broken page'));
  await until(() => preview!.width === 0);
  expect(preview!.width).toBe(0);
  expect(getComputedStyle(preview!).display).toBe('none');
});

test('a page that fails to draw says so, for the thumbnails not to wait for it', async () => {
  const widths: number[] = [];
  let failed = 0;
  const broken = Promise.reject(new Error('broken page'));
  broken.catch(() => {});
  const finish = [Promise.resolve(), broken];
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(PageCanvas, {
    target,
    props: {
      doc: fakeDoc(widths, finish),
      number: 1,
      w: 600,
      h: 800,
      label: 'page',
      onFailed: () => failed++,
    },
  });
  await until(() => failed > 0);
  expect(failed).toBe(1);
});
