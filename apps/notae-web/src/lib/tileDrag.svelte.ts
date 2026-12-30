// Tiles that are moved by holding them, or dragging them with a mouse, to their place in their list: an open set's
// (SetView.svelte) and the set cards (SetCards.svelte). Called while a component is set up, once for each list.
import type { Attachment } from 'svelte/attachments';
import { glide } from './motion';
import { nearestSlot, shownAt, type Slot } from './reorder';

export interface TileDragOptions {
  /** The tiles' ids in the core's order, one for each `li`. */
  ids: () => string[];
  canMove: (id: string) => boolean;
  /** The tile was dropped on another place. */
  drop: (id: string, index: number) => void;
  /** The tile moves one place, from the keyboard or a screen reader. */
  step: (id: string, delta: -1 | 1) => void;
}

export type TileDrag = ReturnType<typeof tileDrag>;

export function tileDrag(options: TileDragOptions) {
  /** How long a tile is held to lift it (the library's long press), and how far a press may move before it is a scroll. */
  const LONG_PRESS_MS = 500;
  const SLOP_PX = 10;
  /** A tile held this near the window's top or foot scrolls the page, at most this fast. */
  const EDGE_PX = 96;
  const EDGE_PX_PER_MS = 0.9;

  let grid = $state<HTMLElement>();

  /** A press on a tile that may yet lift it. */
  let press: {
    timer: ReturnType<typeof setTimeout>;
    li: HTMLElement;
    x: number;
    y: number;
    mouse: boolean;
  } | null = null;

  /** Where the pointer is, in the window, and whether it has moved since the tile lifted. */
  let pointer = { x: 0, y: 0, moved: false };

  /** The press lifted a tile: the click that ends it opens nothing. */
  let lifted = false;

  /**
   * The tile in the hand: its place in the set, the slot it is over, the slots as the grid laid them out, where the
   * pointer holds it and how far it is drawn from its place. Dropped, it holds the order it was dropped on ([dropped])
   * until the core's new order arrives.
   */
  let drag = $state<{
    id: string;
    from: number;
    to: number;
    slots: Slot[];
    grab: { x: number; y: number };
    dx: number;
    dy: number;
    on: string;
    dropped?: string;
  } | null>(null);

  const order = $derived(options.ids().join('\n'));

  /**
   * The drag in progress, or the drop the core has not answered yet: once the new order arrives, every tile is where it
   * shows, so the room the tiles made and the dropped tile's offset go in the same update as the new order. Pieces that
   * came or went meanwhile end a drag.
   */
  const moving = $derived(drag !== null && drag.on === order ? drag : null);
  $effect(() => {
    if (drag !== null && drag.on !== order) drag = null;
  });

  function lift(): void {
    if (press === null || grid === undefined) return;
    const { li, x, y } = press;
    pressEnd();
    const tiles = [...grid.children] as HTMLElement[];
    const from = tiles.indexOf(li);
    const id = options.ids()[from];
    if (id === undefined || !options.canMove(id)) return;
    // Tiles still gliding from the last move are measured where they end.
    for (const tile of tiles) for (const glide of tile.getAnimations()) glide.finish();
    const box = grid.getBoundingClientRect();
    const slots = tiles.map((tile) => {
      const { left, top, width, height } = tile.getBoundingClientRect();
      return { left: left - box.left, top: top - box.top, width, height };
    });
    const own = slots[from]!;
    const grab = { x: x - box.left - own.left, y: y - box.top - own.top };
    lifted = true;
    pointer = { x, y, moved: false };
    drag = { id, from, to: from, slots, grab, dx: 0, dy: 0, on: order };
    requestAnimationFrame((now) => scrollAtEdge(now, now));
  }

  /** Puts the held tile under the pointer and the others where they make room for it. */
  function follow(): void {
    if (drag === null || drag.dropped !== undefined || grid === undefined) return;
    const box = grid.getBoundingClientRect();
    const own = drag.slots[drag.from]!;
    // Kept inside the grid: one past its foot would make the page longer, and scrolling to that foot never end.
    const inside = (at: number, room: number) => Math.max(0, Math.min(at, room));
    const left = inside(pointer.x - box.left - drag.grab.x, box.width - own.width);
    const top = inside(pointer.y - box.top - drag.grab.y, box.height - own.height);
    drag.dx = left - own.left;
    drag.dy = top - own.top;
    drag.to = nearestSlot(drag.slots, { left, top }, own);
  }

  function scrollAtEdge(now: number, before: number): void {
    if (drag === null || drag.dropped !== undefined) return;
    const past =
      Math.min(0, pointer.y - EDGE_PX) + Math.max(0, pointer.y - (window.innerHeight - EDGE_PX));
    if (pointer.moved && past !== 0) {
      const speed = Math.max(-1, Math.min(1, past / EDGE_PX)) * EDGE_PX_PER_MS;
      window.scrollBy(0, speed * Math.min(now - before, 50));
      follow();
    }
    requestAnimationFrame((next) => scrollAtEdge(next, now));
  }

  function pressEnd(): void {
    if (press !== null) clearTimeout(press.timer);
    press = null;
  }

  function pressStart(event: PointerEvent): void {
    lifted = false;
    pressEnd();
    if (!event.isPrimary || event.button > 0 || options.ids().length < 2) return;
    // The last drop is still settling.
    if (drag !== null) return;
    const target = event.target as Element;
    const li = target.closest('li');
    if (li === null || target.closest('.more') !== null) return;
    press = {
      timer: setTimeout(lift, LONG_PRESS_MS),
      li,
      x: event.clientX,
      y: event.clientY,
      mouse: event.pointerType === 'mouse',
    };
  }

  function pointerMove(event: PointerEvent): void {
    if (!event.isPrimary) return;
    if (press !== null) {
      if (Math.hypot(event.clientX - press.x, event.clientY - press.y) <= SLOP_PX) return;
      // A finger that moves scrolls the page; a mouse has nothing else to do with a tile than drag it.
      if (press.mouse) lift();
      else pressEnd();
    }
    if (drag === null || drag.dropped !== undefined) return;
    pointer = { x: event.clientX, y: event.clientY, moved: true };
    follow();
  }

  function pointerUp(event: PointerEvent): void {
    if (!event.isPrimary) return;
    pressEnd();
    // The click comes right after, or, once the finger has moved, not at all.
    if (lifted) setTimeout(() => (lifted = false), 300);
    if (drag === null || drag.dropped !== undefined) return;
    const { id, from, to, slots } = drag;
    if (to === from) {
      drag = null;
      return;
    }
    // The tile glides onto the slot it lands on and waits there with the others for the new order: no jump back first.
    drag.dx = slots[to]!.left - slots[from]!.left;
    drag.dy = slots[to]!.top - slots[from]!.top;
    drag.dropped = order;
    options.drop(id, to);
  }

  function cancel(): void {
    pressEnd();
    if (drag?.dropped === undefined) drag = null;
  }

  /** The app's Back (Escape, the browser's Back) during a drag ends it, the tile back in its place: true says it did. */
  function back(): boolean {
    if (drag === null || drag.dropped !== undefined) return false;
    drag = null;
    return true;
  }

  /** The control the keyboard was on when it moved its tile: the grid moves the tile in the page, which drops focus. */
  let focused: HTMLElement | null = null;

  /** Moves an entry one place; Ctrl + ← and → do it from the keyboard, two hidden buttons for a screen reader. */
  function step(i: number, delta: -1 | 1): void {
    const ids = options.ids();
    const id = ids[i];
    if (id === undefined || !options.canMove(id) || ids[i + delta] === undefined) return;
    focused = document.activeElement as HTMLElement | null;
    options.step(id, delta);
  }

  $effect(() => {
    void order;
    if (focused?.isConnected) focused.focus();
    focused = null;
  });

  $effect(() => {
    const ol = grid;
    if (ol === undefined) return;
    const listeners = new AbortController();
    const { signal } = listeners;
    ol.addEventListener('pointerdown', pressStart, { signal });
    // The page must not scroll under a held tile; only a listener that is not passive can say so.
    ol.addEventListener(
      'touchmove',
      (event) => {
        if (drag !== null && event.cancelable) event.preventDefault();
      },
      { signal, passive: false },
    );
    // A long press on a touch screen would open the browser's menu, and a dragged picture would leave as a file.
    ol.addEventListener(
      'contextmenu',
      (event) => {
        if (drag !== null || press !== null) event.preventDefault();
      },
      { signal },
    );
    ol.addEventListener('dragstart', (event) => event.preventDefault(), { signal });
    ol.addEventListener(
      'click',
      (event) => {
        if (!lifted) return;
        lifted = false;
        event.stopPropagation();
        event.preventDefault();
      },
      { signal, capture: true },
    );
    ol.addEventListener(
      'keydown',
      (event) => {
        const delta = event.key === 'ArrowLeft' ? -1 : event.key === 'ArrowRight' ? 1 : null;
        const li = (event.target as Element).closest('li');
        if (delta === null || li === null || !event.ctrlKey || event.shiftKey || event.altKey)
          return;
        event.preventDefault();
        step([...ol.children].indexOf(li), delta);
      },
      { signal },
    );
    return () => {
      listeners.abort();
      pressEnd();
    };
  });

  /**
   * A tile glides from its old place to its new one when the set changes order (Ctrl + ← or →, Sort set: W4, Medium);
   * glide() honours less motion.
   */
  function reorder(node: Element, { from }: { from: DOMRect; to: DOMRect }) {
    // eslint-disable-next-line svelte/prefer-svelte-reactivity -- handed over once, not state anything shows
    glide(new Map([[node, from]]));
    return { duration: 0 };
  }

  /** How tile [i] is drawn off its place: the held one under the pointer, those that make room on their new slot. */
  function shift(i: number): string | null {
    if (moving === null) return null;
    const { from, to, slots, dx, dy } = moving;
    if (i === from) return `translate(${dx}px, ${dy}px)`;
    const [own, slot] = [slots[i]!, slots[shownAt(i, from, to)]!];
    if (own === slot) return null;
    return `translate(${slot.left - own.left}px, ${slot.top - own.top}px)`;
  }

  /** The list's own listeners, and the window's for a pointer that leaves it. */
  const list: Attachment<HTMLElement> = (element) => {
    grid = element;
    const listeners = new AbortController();
    const { signal } = listeners;
    window.addEventListener('pointermove', pointerMove, { signal });
    window.addEventListener('pointerup', pointerUp, { signal });
    window.addEventListener('pointercancel', cancel, { signal });
    window.addEventListener('scroll', follow, { signal, passive: true });
    return () => {
      listeners.abort();
      grid = undefined;
    };
  };

  return {
    list,
    back,
    step,
    reorder,
    shift,
    /** Where tile [i] shows during a drag. */
    shownAt: (i: number) => (moving === null ? i : shownAt(i, moving.from, moving.to)),
    dragged: (i: number) => moving !== null && moving.dropped === undefined && moving.from === i,
    settling: (i: number) => moving?.dropped !== undefined && moving.from === i,
    get moving() {
      return moving !== null;
    },
  };
}
