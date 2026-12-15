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
function fakeDoc(widths: number[], finish: Promise<void>[]): PDFDocumentProxy {
  const viewport = (scale: number) => ({ width: 600 * scale, height: 800 * scale });
  const page = {
    getViewport: ({ scale }: { scale: number }) => viewport(scale),
    render: ({ viewport: v }: { viewport: { width: number } }) => {
      widths.push(Math.round(v.width));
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
