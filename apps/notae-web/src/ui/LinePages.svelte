<script lang="ts">
  // A score's native notation, one line of music a page (PageArea.kt with `look.lines`), without
  // gaps, in the app's text colour on its background, again when the theme changes. A drawing made
  // for a width is `width` CSS pixels wide (linePageWidth: the notation size, or less to keep the
  // side margins), centred; a phone's window cuts the page's `blank` sides off (#217). An old one (`width` null) is as wide as the window up to MAX_WIDTH. Every line has its height from the start; only those near the window are drawn.
  // With White background (`white`, dark theme only) the music is black on white instead, beside the lines too.
  // With a bar map (`onPick`), the notes on bars have numbered markers over their bars (`marks`); a bar is picked
  // by a tap while `picking`, or by holding it (or the context menu) at any time (#215).
  // The lines may come from several drawings, one after another (All pages); each has its marks over it (`layer`).
  import { tick, untrack, type Snippet } from 'svelte';
  import type { PDFDocumentProxy } from 'pdfjs-dist';
  import { t } from '../lib/i18n';
  import { pageCssSize } from '../lib/viewer-math';
  import PageCanvas from './PageCanvas.svelte';

  let {
    lines,
    layer,
    start,
    width: lineWidth,
    blank = 0,
    white = false,
    onLine,
    onBeyond,
    marks = [],
    onMark,
    picking = false,
    onPick,
  }: {
    /** Each line: its drawing, its page there from 1, and its size in points. */
    lines: { doc: PDFDocumentProxy; number: number; w: number; h: number }[];
    /** The marks over line [index], [size] in CSS pixels. */
    layer?: Snippet<[index: number, size: { w: number; h: number }]>;
    /** The line to open at, from 0. */
    start: number;
    /** Drawn for a width: each page this many CSS pixels wide; null for an old drawing. */
    width: number | null;
    /** How much of each side of such a page is blank, which a narrower window may cut off. */
    blank?: number;
    white?: boolean;
    /** The line being read, the first in the window, when it changes. */
    onLine: (line: number) => void;
    /** A turn past the last line (1) or before the first (-1). */
    onBeyond: (by: number) => void;
    /** The notes on bars: the line each is on, from 0, where across it (a part of its width), and its number. */
    marks?: { line: number; x: number; number: number; bar: number; label: string }[];
    onMark?: (bar: number) => void;
    /** A tap on a line picks a bar (Note). */
    picking?: boolean;
    /** A bar was picked on [line] at [x], a part of its width; without it bars cannot be picked. */
    onPick?: (line: number, x: number) => void;
  } = $props();

  /** How long a press is held before it picks a bar, and how far it may move. */
  const HOLD_MILLIS = 500;
  const HOLD_SLOP = 10;
  let hold: { timer: ReturnType<typeof setTimeout>; x: number; y: number } | null = null;
  /** A hold picked a bar: the click that ends it is not a tap. */
  let held = false;

  /** Wider, the notes are larger than print needs and fewer lines fit. */
  const MAX_WIDTH = 900;
  /** The part of the window a turn scrolls by; the rest stays, so a line cut at the edge shows whole. */
  const TURN = 0.85;

  let list = $state<HTMLElement | null>();
  let rows = $state<HTMLElement | null>();
  let width = $state(0);
  /** How much wider the pages are than the window, when that is all blank: cut off evenly, with nothing to scroll to. */
  const cut = $derived.by(() => {
    const over = width > 0 && lineWidth !== null ? lineWidth - width : 0;
    return over > 0 && over <= 2 * blank ? over : 0;
  });
  let line = untrack(() => start);
  /** The theme's text colour, which the lines are drawn in. */
  let ink = $state<string>();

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
    if (!list || !rows) return;
    const top = list.scrollTop;
    // The last line that starts at the window's top or above, halving: a file may have hundreds.
    let first = 0;
    let last = rows.children.length - 1;
    while (first < last) {
      const middle = Math.ceil((first + last) / 2);
      if ((rows.children[middle] as HTMLElement).offsetTop <= top + 1) first = middle;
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
      if (list) list.scrollTop = (rows?.children[line] as HTMLElement | undefined)?.offsetTop ?? 0;
    });
  });

  // The text colour now, and again when light or dark, or forced colours, change.
  $effect(() => {
    const from = list;
    if (!from) return;
    const read = () => (ink = getComputedStyle(from).color);
    read();
    const themes = ['(prefers-color-scheme: dark)', '(forced-colors: active)'].map(matchMedia);
    for (const theme of themes) theme.addEventListener('change', read);
    return () => {
      for (const theme of themes) theme.removeEventListener('change', read);
    };
  });

  /** Shows [line] at the top of the window. */
  export function show(line: number): void {
    const box = rows?.children[line] as HTMLElement | undefined;
    if (list && box) list.scrollTop = box.offsetTop;
  }

  function pickAt(line: number, event: MouseEvent): void {
    const box = (event.currentTarget as HTMLElement).getBoundingClientRect();
    if (box.width > 0) onPick?.(line, (event.clientX - box.left) / box.width);
  }

  function stopHold(): void {
    if (hold !== null) clearTimeout(hold.timer);
    hold = null;
  }

  function pressed(line: number, event: PointerEvent): void {
    held = false;
    stopHold();
    if (onPick === undefined || !event.isPrimary || event.button > 0) return;
    const target = event.currentTarget as HTMLElement;
    const { clientX, clientY } = event;
    hold = {
      x: clientX,
      y: clientY,
      timer: setTimeout(() => {
        hold = null;
        held = true;
        const box = target.getBoundingClientRect();
        if (box.width > 0) onPick?.(line, (clientX - box.left) / box.width);
      }, HOLD_MILLIS),
    };
  }

  function moved(event: PointerEvent): void {
    if (hold !== null && Math.hypot(event.clientX - hold.x, event.clientY - hold.y) > HOLD_SLOP)
      stopHold();
  }

  function clicked(line: number, event: MouseEvent): void {
    if (held) {
      held = false;
      event.stopPropagation();
    } else if (picking && onPick !== undefined) {
      event.stopPropagation();
      pickAt(line, event);
    }
  }

  /** A right click, or a touch browser's own hold: the same as holding. */
  function menu(line: number, event: MouseEvent): void {
    if (onPick === undefined) return;
    event.preventDefault();
    stopHold();
    if (held) return;
    held = true;
    pickAt(line, event);
  }

  $effect(() => stopHold);

  const sizeOf = (points: { w: number; h: number }) =>
    pageCssSize(
      points,
      { w: lineWidth ?? Math.min(width, MAX_WIDTH), h: Infinity },
      { type: 'FitWidth' },
      1,
    );
</script>

<div class="lines" class:white bind:this={list} bind:clientWidth={width} onscroll={scrolled}>
  <div class:cut={cut > 0} bind:this={rows}>
    {#if width > 0 && ink !== undefined}
      {#each lines as points, index (index)}
        {@const size = sizeOf(points)}
        <!-- Picking a bar is also open to the keyboard through the list of notes; the lines are pictures. -->
        <!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_static_element_interactions -->
        <div
          class="line"
          class:picking={picking && onPick !== undefined}
          style:margin-inline={cut > 0 ? `${-cut / 2}px` : undefined}
          onpointerdown={(event) => pressed(index, event)}
          onpointermove={moved}
          onpointerup={stopHold}
          onpointercancel={stopHold}
          onpointerleave={stopHold}
          onclick={(event) => clicked(index, event)}
          oncontextmenu={(event) => menu(index, event)}
        >
          <PageCanvas
            doc={points.doc}
            number={points.number}
            w={size.w}
            h={size.h}
            label={t('viewer_line_description', index + 1, lines.length)}
            lazy
            root={list ?? undefined}
            ink={white ? undefined : ink}
          >
            {@render layer?.(index, size)}
          </PageCanvas>
          {#each marks.filter((mark) => mark.line === index) as mark (mark.bar)}
            <button
              type="button"
              class="bar-mark"
              style:left="{mark.x * 100}%"
              aria-label={mark.label}
              onpointerdown={(event) => event.stopPropagation()}
              onclick={(event) => {
                event.stopPropagation();
                onMark?.(mark.bar);
              }}
            >
              {mark.number}
            </button>
          {/each}
        </div>
      {/each}
    {/if}
  </div>
</div>

<style>
  .lines {
    position: absolute;
    isolation: isolate;
    inset: 0;
    overflow: auto;
    scrollbar-gutter: stable;
    background: var(--bg);
  }
  /* Clipped, not hidden: nothing can scroll to the blank past the edges. */
  .cut {
    overflow-x: clip;
  }
  /* White in forced colours too; the scroll bar goes with it. */
  .lines.white {
    forced-color-adjust: none;
    color-scheme: light;
    background: var(--paper);
  }
  .line {
    position: relative;
    width: fit-content;
    margin: 0 auto;
    -webkit-touch-callout: none;
    user-select: none;
  }
  .line.picking {
    cursor: crosshair;
  }
  .line > :global(.page) {
    box-shadow: none;
  }
  /* A note on a bar: a small numbered disc over the middle of the bar, at the top of its line. */
  .bar-mark {
    position: absolute;
    z-index: 2;
    top: 2px;
    display: grid;
    place-items: center;
    box-sizing: border-box;
    min-width: 22px;
    height: 22px;
    padding: 0 6px;
    border: none;
    border-radius: 11px;
    transform: translateX(-50%);
    background: var(--accent);
    color: var(--on-accent);
    font: inherit;
    font-size: 0.75rem;
    font-weight: 600;
    line-height: 1;
    cursor: pointer;
  }
  /* The target is 44 px around the disc. */
  .bar-mark::before {
    content: '';
    position: absolute;
    inset: -11px;
  }
</style>
