<script lang="ts">
  // One page of a score, `w`×`h` CSS pixels, drawn by pdf.js on white into a canvas of at most
  // canvasPixels(); a big page shows at half the resolution first. A `lazy` page holds its canvas only while within one screen of its scrolling
  // `root`; leaving, the canvas gives its memory back (width = height = 0), as iOS caps what
  // all canvases may hold. With an `ink` colour the page is tinted after drawing: white goes clear
  // and black the ink (native notation in the app's colours).
  import type { PDFDocumentProxy, PDFPageProxy, RenderTask } from 'pdfjs-dist';
  import type { Snippet } from 'svelte';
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
    children,
  }: {
    doc: PDFDocumentProxy;
    /** The page in the PDF, from 1. */
    number: number;
    w: number;
    h: number;
    label: string;
    /** Drawn only near the screen of `root`, which it scrolls in. */
    lazy?: boolean;
    root?: HTMLElement;
    /** A CSS colour to draw the page in, on a clear ground. */
    ink?: string;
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
    if (target === undefined || !near) return;
    const size = { width, height };
    const from = pdf;
    const at = pageNumber;
    const colour = ink;
    let stopped = false;
    let page: PDFPageProxy | null = null;
    let task: RenderTask | null = null;
    /** The page drawn [w]×[h] on a canvas of its own. */
    const drawOwn = async (from: PDFPageProxy, w: number, h: number) => {
      const drawn = document.createElement('canvas');
      drawn.width = w;
      drawn.height = h;
      const viewport = from.getViewport({ scale: w / from.getViewport({ scale: 1 }).width });
      task = from.render({ canvas: drawn, viewport, background: 'white' });
      await task.promise;
      return drawn;
    };
    /** Puts [drawn] on the page, stretched to its full size, and lets go of its memory. */
    const show = (drawn: HTMLCanvasElement) => {
      if (!stopped) target.getContext('2d')?.drawImage(drawn, 0, 0, size.width, size.height);
      drawn.width = 0;
    };
    void (async () => {
      page = await from.getPage(at);
      if (stopped) return;
      target.width = size.width;
      target.height = size.height;
      // A big page: a quarter of the pixels first, quick to draw, then the sharp page over it (#166).
      const preview = colour === undefined ? previewSize(size) : null;
      if (preview !== null) {
        show(await drawOwn(page, preview.width, preview.height));
        if (stopped) return;
        show(await drawOwn(page, size.width, size.height));
        return;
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
      if (colour === undefined || stopped) return;
      const image = drawn.getContext('2d')?.getImageData(0, 0, size.width, size.height);
      if (image === undefined) return;
      tint(image.data, rgbOf(colour));
      target.getContext('2d')?.putImageData(image, 0, 0);
      drawn.width = 0;
    })().catch(() => {
      // Cancelled, or the score closed under the render: the page shows blank.
    });
    return () => {
      stopped = true;
      task?.cancel();
      target.width = 0;
      target.height = 0;
      page?.cleanup();
    };
  });
</script>

<div
  class="page"
  class:inked={ink !== undefined}
  role="img"
  aria-label={label}
  style:width="{w}px"
  style:height="{h}px"
  bind:this={box}
>
  <canvas bind:this={canvas} width="0" height="0"></canvas>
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
</style>
