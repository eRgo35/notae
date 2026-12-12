<script lang="ts">
  // A score's native notation, one line of music a page, as one sheet of paper (PageArea.kt with
  // `look.lines`): as wide as the window up to MAX_WIDTH, without gaps. Every line has its height
  // from the start; only those near the window are drawn.
  import { tick, untrack } from 'svelte';
  import type { PDFDocumentProxy } from 'pdfjs-dist';
  import { t } from '../lib/i18n';
  import { pageCssSize } from '../lib/viewer-math';
  import PageCanvas from './PageCanvas.svelte';

  let {
    doc,
    sizes,
    start,
    onLine,
    onBeyond,
  }: {
    doc: PDFDocumentProxy;
    /** Each line's size in points. */
    sizes: { w: number; h: number }[];
    /** The line to open at, from 0. */
    start: number;
    /** The line being read, the first in the window, when it changes. */
    onLine: (line: number) => void;
    /** A turn past the last line (1) or before the first (-1). */
    onBeyond: (by: number) => void;
  } = $props();

  /** Wider, the notes are larger than print needs and fewer lines fit. */
  const MAX_WIDTH = 900;
  /** The part of the window a turn scrolls by; the rest stays, so a line cut at the edge shows whole. */
  const TURN = 0.85;

  let list = $state<HTMLElement | null>();
  let width = $state(0);
  let line = untrack(() => start);

  /** The element that scrolls. */
  export const column = () => list;

  export function turn(by: number): void {
    if (!list) return;
    const { scrollTop, clientHeight, scrollHeight } = list;
    if (by > 0 ? scrollTop + clientHeight >= scrollHeight - 1 : scrollTop <= 0) onBeyond(by);
    else list.scrollBy({ top: by * TURN * clientHeight });
  }

  function scrolled(): void {
    // A scroll event may still come once the view is gone.
    if (!list) return;
    const top = list.scrollTop;
    // The last line that starts at the window's top or above, halving: a file may have hundreds.
    let first = 0;
    let last = list.children.length - 1;
    while (first < last) {
      const middle = Math.ceil((first + last) / 2);
      if ((list.children[middle] as HTMLElement).offsetTop <= top + 1) first = middle;
      else last = middle - 1;
    }
    if (first === line) return;
    line = first;
    onLine(line);
  }

  // Opens at `start`, and keeps the line being read when the window's width changes every height.
  $effect(() => {
    if (width === 0) return;
    // The lines get their places from the width, after this effect the first time.
    void tick().then(() => {
      if (list) list.scrollTop = (list.children[line] as HTMLElement | undefined)?.offsetTop ?? 0;
    });
  });

  const sizeOf = (points: { w: number; h: number }) =>
    pageCssSize(points, { w: Math.min(width, MAX_WIDTH), h: Infinity }, { type: 'FitWidth' }, 1);
</script>

<div class="lines" bind:this={list} bind:clientWidth={width} onscroll={scrolled}>
  {#if width > 0}
    {#each sizes as points, index (index)}
      {@const size = sizeOf(points)}
      <PageCanvas
        {doc}
        number={index + 1}
        w={size.w}
        h={size.h}
        label={t('viewer_line_description', index + 1, sizes.length)}
        lazy
        root={list ?? undefined}
      />
    {/each}
  {/if}
</div>

<style>
  .lines {
    position: absolute;
    inset: 0;
    overflow: auto;
    scrollbar-gutter: stable;
    background: var(--paper);
  }
  .lines > :global(.page) {
    margin: 0 auto;
    box-shadow: none;
  }
</style>
