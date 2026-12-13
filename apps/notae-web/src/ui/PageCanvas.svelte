<script lang="ts">
  // One page of a score, `w`×`h` CSS pixels, drawn by pdf.js on white into a canvas of at most
  // canvasPixels(). A `lazy` page holds its canvas only while within one screen of its scrolling
  // `root`; leaving, the canvas gives its memory back (width = height = 0), as iOS caps what
  // all canvases may hold.
  import type { PDFDocumentProxy, PDFPageProxy, RenderTask } from 'pdfjs-dist';
  import type { Snippet } from 'svelte';
  import { canvasPixels, canvasSize } from '../lib/viewer-math';

  let {
    doc,
    number,
    w,
    h,
    label,
    lazy = false,
    root,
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
    /** What lies over the page: its drawings. */
    children?: Snippet;
  } = $props();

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
    let stopped = false;
    let page: PDFPageProxy | null = null;
    let task: RenderTask | null = null;
    void (async () => {
      page = await from.getPage(at);
      if (stopped) return;
      const viewport = page.getViewport({
        scale: size.width / page.getViewport({ scale: 1 }).width,
      });
      target.width = size.width;
      target.height = size.height;
      task = page.render({ canvas: target, viewport, background: 'white' });
      await task.promise;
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
  canvas {
    display: block;
    width: 100%;
    height: 100%;
  }
</style>
