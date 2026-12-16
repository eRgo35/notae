<script module lang="ts">
  /**
   * Turns to draw, [count] at a time: each caller waits for a turn and gives it back with the function it gets (more
   * than once does nothing). The thumbnails take theirs, so they never crowd the pages' own drawing (#166).
   */
  export function drawSlots(count: number): () => Promise<() => void> {
    let drawing = 0;
    const waiting: (() => void)[] = [];
    return () =>
      new Promise((resolve) => {
        const start = () => {
          drawing++;
          let given = false;
          resolve(() => {
            if (given) return;
            given = true;
            drawing--;
            waiting.shift()?.();
          });
        };
        if (drawing < count) start();
        else waiting.push(start);
      });
  }
</script>

<script lang="ts">
  // One page of a score, `w`×`h` CSS pixels, drawn by pdf.js on white into a canvas of at most
  // canvasPixels(); a big page shows at half the resolution first, from a small canvas over it. A `lazy` page holds its canvas only while within one screen of its scrolling
  // `root`; leaving, the canvas gives its memory back (width = height = 0), as iOS caps what
  // all canvases may hold. With an `ink` colour the page is tinted after drawing: white goes clear
  // and black the ink (native notation in the app's colours).
  import type { PDFDocumentProxy, PDFPageProxy, RenderTask } from 'pdfjs-dist';
  import { untrack, type Snippet } from 'svelte';
  import { canvasPixels, canvasSize, rgbOf, tint } from '../lib/viewer-math';

  let {
    doc,
    number,
    w,
    h,
    label,
    lazy = false,
    root,
    ink,
    slot,
    onDrawn,
    onFailed,
    children,
  }: {
    doc: PDFDocumentProxy;
    /** The page in the PDF, from 1. */
    number: number;
    w: number;
    h: number;
    /** What a screen reader says for the page; without one the page is a picture only (a thumbnail in a button). */
    label?: string;
    /** Drawn only near the screen of `root`, which it scrolls in. */
    lazy?: boolean;
    root?: HTMLElement;
    /** A CSS colour to draw the page in, on a clear ground. */
    ink?: string;
    /** Waits for a turn to draw (drawSlots), given back once drawn. */
    slot?: () => Promise<() => void>;
    /** Called each time the page is drawn sharp. */
    onDrawn?: () => void;
    /** Called when the page could not be drawn, not when it stopped (the page left, or the score closed). */
    onFailed?: () => void;
    /** What lies over the page: its drawings. */
    children?: Snippet;
  } = $props();

  /** Below this many pixels a page draws quickly enough without a preview. */
  const PREVIEW_FROM_PIXELS = 250_000;

  /** Half the width and height of [size], when it is big enough to be worth a preview. */
  function previewSize(size: { width: number; height: number }) {
    if (size.width * size.height < PREVIEW_FROM_PIXELS) return null;
    return { width: Math.ceil(size.width / 2), height: Math.ceil(size.height / 2) };
  }

  let box = $state<HTMLElement>();
  let canvas = $state<HTMLCanvasElement>();
  /** The quick preview of a big page, over it while the sharp page draws. */
  let cover = $state<HTMLCanvasElement>();
  let near = $state(false);
  // Plain values, so a new snapshot that leaves the page as it was does not draw it again.
  const pdf = $derived(doc);
  const pageNumber = $derived(number);
  const width = $derived(canvasSize(w, h, devicePixelRatio, canvasPixels()).width);
  const height = $derived(canvasSize(w, h, devicePixelRatio, canvasPixels()).height);

  $effect(() => {
    if (!lazy) {
      near = true;
      return;
    }
    if (box === undefined || root === undefined) return;
    const observer = new IntersectionObserver(
      (entries) => {
        const entry = entries.at(-1);
        if (entry !== undefined) near = entry.isIntersecting;
      },
      { root, rootMargin: '100% 0px' },
    );
    observer.observe(box);
    return () => observer.disconnect();
  });

  $effect(() => {
    const target = canvas;
    const over = cover;
    if (target === undefined || !near) return;
    const size = { width, height };
    const from = pdf;
    const at = pageNumber;
    const colour = ink;
    const [take, drawnSharp, notDrawn] = untrack(() => [slot, onDrawn, onFailed]);
    let stopped = false;
    let release: (() => void) | undefined;
    let page: PDFPageProxy | null = null;
    let task: RenderTask | null = null;
    /** Draws the page on [on], [w]×[h] pixels, over white. */
    const draw = async (from: PDFPageProxy, on: HTMLCanvasElement, w: number, h: number) => {
      on.width = w;
      on.height = h;
      const viewport = from.getViewport({ scale: w / from.getViewport({ scale: 1 }).width });
      task = from.render({ canvas: on, viewport, background: 'white' });
      await task.promise;
    };
    /** The page drawn sharp on its canvas, or false when it stopped first. */
    const drawPage = async (): Promise<boolean> => {
      release = await take?.();
      if (stopped) return false;
      page = await from.getPage(at);
      if (stopped) return false;
      target.width = size.width;
      target.height = size.height;
      // A big page: a quarter of the pixels first, quick to draw, then the sharp page under it on the page's own
      // canvas, so no second full-size canvas is held (#166; iOS caps what all canvases may hold).
      const quick = colour === undefined && over !== undefined ? previewSize(size) : null;
      if (quick !== null && over !== undefined) {
        over.hidden = false;
        await draw(page, over, quick.width, quick.height);
        if (stopped) return false;
        await draw(page, target, size.width, size.height);
        // pdf.js's canvas is opaque: at no size it would show black.
        over.hidden = true;
        over.width = 0;
        over.height = 0;
        return !stopped;
      }
      const viewport = page.getViewport({
        scale: size.width / page.getViewport({ scale: 1 }).width,
      });
      // pdf.js draws on an opaque canvas, so a tinted page is drawn on another first.
      const drawn = colour === undefined ? target : document.createElement('canvas');
      drawn.width = size.width;
      drawn.height = size.height;
      task = page.render({ canvas: drawn, viewport, background: 'white' });
      await task.promise;
      if (colour === undefined || stopped) return !stopped;
      const image = drawn.getContext('2d')?.getImageData(0, 0, size.width, size.height);
      if (image === undefined) return false;
      tint(image.data, rgbOf(colour));
      target.getContext('2d')?.putImageData(image, 0, 0);
      drawn.width = 0;
      return !stopped;
    };
    drawPage()
      .then((sharp) => {
        if (sharp) drawnSharp?.();
      })
      .catch(() => {
        // Cancelled, or the score closed under the render: the page shows blank, without the preview's cover.
        if (!stopped) notDrawn?.();
        if (over !== undefined) {
          over.hidden = true;
          over.width = 0;
          over.height = 0;
        }
      })
      .finally(() => release?.());
    return () => {
      stopped = true;
      task?.cancel();
      target.width = 0;
      target.height = 0;
      if (over !== undefined) {
        over.hidden = true;
        over.width = 0;
        over.height = 0;
      }
      page?.cleanup();
    };
  });
</script>

<div
  class="page"
  class:inked={ink !== undefined}
  role={label === undefined ? undefined : 'img'}
  aria-label={label}
  style:width="{w}px"
  style:height="{h}px"
  bind:this={box}
>
  <canvas bind:this={canvas} width="0" height="0"></canvas>
  <canvas class="cover" bind:this={cover} width="0" height="0" hidden></canvas>
  {@render children?.()}
</div>

<style>
  .page {
    position: relative;
    flex: none;
    background: var(--paper);
    box-shadow: var(--page-shadow);
  }
  .page.inked {
    background: none;
    box-shadow: none;
  }
  canvas {
    display: block;
    width: 100%;
    height: 100%;
  }
  .cover {
    position: absolute;
    inset: 0;
  }
  .cover[hidden] {
    display: none;
  }
</style>
