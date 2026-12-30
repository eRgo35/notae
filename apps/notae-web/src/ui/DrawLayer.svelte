<script lang="ts">
  // The drawings on one page of a set's piece (Drawing.kt `PageDrawings`), as SVG over the page,
  // and in drawing mode the pointer input (Pointer Events): a pen draws and its eraser end erases;
  // a finger draws until a pen has been seen, then it moves the page, so a resting palm never draws;
  // two fingers move the page; a mouse draws. The browser pans nothing here (touch-action: none):
  // whether a touch draws is known only once it is down, and a pen must never scroll (Chromium and
  // WebKit pan for a pen as for a finger), so a finger that moves the page scrolls it by hand. The
  // text tool places a text, or offers to delete the one tapped. A text's size is a fraction of the
  // page height, as on Android.
  import type { Overlay, Stroke } from '../lib/core/types';
  import { BLACK, cssColor, routeTouch, type DrawTool } from '../lib/drawing';

  let {
    page,
    w,
    h,
    overlay,
    active,
    drawing,
    tool,
    stylusSeen,
    line = false,
    black = '#000',
    onBegin,
    onExtend,
    onEnd,
    onCancel,
    onStylus,
    onText,
    onTextTap,
  }: {
    /** The page's index in the PDF, as the overlay counts pages. */
    page: number;
    w: number;
    h: number;
    overlay: Overlay | null;
    active: { page: number; stroke: Stroke } | null;
    drawing: boolean;
    tool: DrawTool;
    stylusSeen: boolean;
    /** A line of music in a strip of them: its marks may go over the lines beside it. */
    line?: boolean;
    /** What black marks show in: the notes' colour on lines. */
    black?: string;
    onBegin: (page: number, x: number, y: number, erase: boolean) => void;
    onExtend: (x: number, y: number) => void;
    onEnd: () => void;
    onCancel: () => void;
    onStylus: () => void;
    onText: (page: number, x: number, y: number) => void;
    onTextTap: (page: number, index: number) => void;
  } = $props();

  let layer = $state<SVGSVGElement>();
  /** The pointers down on the layer; bookkeeping only, nothing is drawn from it. */
  // eslint-disable-next-line svelte/prefer-svelte-reactivity
  const down = new Set<number>();
  let pointer: number | null = null;
  /** Whether the line or erasing under way is a finger's: a second finger cancels it, a palm by a pen does not. */
  let byFinger = false;
  /** A finger moving the page, and where it last was. */
  let pan: { id: number; x: number; y: number } | null = null;

  const shown = $derived(overlay?.pages.find((p) => p.page === page) ?? null);
  const strokes = $derived([
    ...(shown?.strokes ?? []),
    ...(active !== null && active.page === page ? [active.stroke] : []),
  ]);

  function fraction(event: PointerEvent): { x: number; y: number } {
    const box = layer?.getBoundingClientRect();
    if (box === undefined) return { x: 0, y: 0 };
    const clamp = (value: number) => Math.min(1, Math.max(0, value));
    const y = (event.clientY - box.top) / Math.max(1, box.height);
    return {
      x: clamp((event.clientX - box.left) / Math.max(1, box.width)),
      y: line ? y : clamp(y),
    };
  }

  function kind(event: PointerEvent): 'pen' | 'eraser' | 'touch' | 'mouse' {
    if (event.pointerType === 'pen') return (event.buttons & 32) !== 0 ? 'eraser' : 'pen';
    return event.pointerType === 'mouse' ? 'mouse' : 'touch';
  }

  function capture(id: number): void {
    try {
      layer?.setPointerCapture(id);
    } catch {
      // A pointer the browser no longer tracks: its events over the page still come.
    }
  }

  /** The nearest box around the page that scrolls. */
  function scroller(): Element | null {
    for (let at = layer?.parentElement ?? null; at !== null; at = at.parentElement) {
      const { overflowX, overflowY } = getComputedStyle(at);
      const scrolls = /auto|scroll/.test(`${overflowX} ${overflowY}`);
      if (scrolls && (at.scrollHeight > at.clientHeight || at.scrollWidth > at.clientWidth))
        return at;
    }
    return null;
  }

  function startPan(event: PointerEvent): void {
    pan = { id: event.pointerId, x: event.clientX, y: event.clientY };
    capture(event.pointerId);
  }

  function pointerDown(event: PointerEvent): void {
    down.add(event.pointerId);
    const type = kind(event);
    const pen = type === 'pen' || type === 'eraser';
    if (pen && !stylusSeen) onStylus();
    event.preventDefault();
    event.stopPropagation();
    if (pointer !== null) {
      // A second finger turns a finger's line into a gesture, as on Android.
      if (type === 'touch' && byFinger) {
        onCancel();
        pointer = null;
        startPan(event);
      }
      return;
    }
    const route = routeTouch(type, stylusSeen || pen, down.size, drawing);
    if (route === 'move_page') {
      if (pan === null) startPan(event);
      return;
    }
    // While the pen draws, a resting palm moves nothing either.
    pan = null;
    const { x, y } = fraction(event);
    if (tool === 'text' && route === 'draw') {
      onText(page, x, y);
      return;
    }
    capture(event.pointerId);
    pointer = event.pointerId;
    byFinger = type === 'touch';
    onBegin(page, x, y, route === 'erase');
  }

  function pointerMove(event: PointerEvent): void {
    if (pan !== null && event.pointerId === pan.id) {
      event.preventDefault();
      scroller()?.scrollBy(pan.x - event.clientX, pan.y - event.clientY);
      pan = { ...pan, x: event.clientX, y: event.clientY };
      return;
    }
    if (event.pointerId !== pointer) return;
    event.preventDefault();
    const events = event.getCoalescedEvents?.() ?? [];
    for (const each of events.length > 0 ? events : [event]) {
      const { x, y } = fraction(each);
      onExtend(x, y);
    }
  }

  function pointerUp(event: PointerEvent): void {
    down.delete(event.pointerId);
    if (event.pointerId === pan?.id) pan = null;
    if (event.pointerId !== pointer) return;
    pointer = null;
    if (event.type === 'pointercancel') onCancel();
    else onEnd();
  }

  const colorOf = (stroke: Stroke) => (stroke.color === BLACK ? black : cssColor(stroke.color));

  /** A stroke's points in CSS pixels. */
  const points = (stroke: Stroke) => {
    const out: string[] = [];
    for (let i = 0; i + 1 < stroke.points.length; i += 2)
      out.push(`${stroke.points[i]! * w},${stroke.points[i + 1]! * h}`);
    return out.join(' ');
  };
</script>

<svg
  bind:this={layer}
  class="layer"
  class:drawing
  class:on-line={line}
  width={w}
  height={h}
  viewBox="0 0 {w} {h}"
  aria-hidden="true"
  onpointerdown={pointerDown}
  onpointermove={pointerMove}
  onpointerup={pointerUp}
  onpointercancel={pointerUp}
  onclick={(event) => {
    // Drawing never turns the page.
    if (drawing) event.stopPropagation();
  }}
>
  {#each strokes as stroke, i (i)}
    {#if stroke.points.length <= 2}
      <circle
        cx={(stroke.points[0] ?? 0) * w}
        cy={(stroke.points[1] ?? 0) * h}
        r={(stroke.width * w) / 2}
        fill={colorOf(stroke)}
      />
    {:else}
      <polyline
        points={points(stroke)}
        fill="none"
        stroke={colorOf(stroke)}
        stroke-width={stroke.width * w}
        stroke-linecap="round"
        stroke-linejoin="round"
      />
    {/if}
  {/each}
  {#each shown?.texts ?? [] as text, i (i)}
    <!-- The layer is hidden from screen readers: drawings are the reader's own marks on the page. -->
    <!-- svelte-ignore a11y_no_static_element_interactions -->
    <text
      class:tappable={drawing && tool === 'text'}
      x={text.x * w}
      y={text.y * h}
      font-size={text.size * h}
      fill={black}
      dominant-baseline="hanging"
      onpointerdown={(event) => {
        if (!drawing || tool !== 'text') return;
        event.preventDefault();
        event.stopPropagation();
        onTextTap(page, i);
      }}
    >
      {text.text}
    </text>
  {/each}
</svg>

<style>
  .layer {
    position: absolute;
    inset: 0;
    pointer-events: none;
    overflow: visible;
  }
  .layer.drawing {
    pointer-events: auto;
    touch-action: none;
    cursor: crosshair;
  }
  /* Over the pictures of the lines beside it, under the markers of notes on bars. */
  .layer.on-line {
    z-index: 1;
  }
  text {
    font-family: var(--font);
    white-space: pre;
  }
  text.tappable {
    cursor: pointer;
  }
</style>
