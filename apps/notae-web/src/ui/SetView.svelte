<script lang="ts">
  // An open set (T4, LibraryScreen.kt and SetGridDrag.kt): Start, which opens its first piece; then its pieces and text
  // notes as the numbered grid of its pages. A tile held, or dragged with a mouse, is moved to its place in the set right
  // there. A piece shows its details, a note offers Edit note and Remove from set. An empty set offers Add pieces.
  import type { Action, LibraryView, Row, SetEntry } from '../lib/core/types';
  import { t } from '../lib/i18n';
  import { glide } from '../lib/motion';
  import { nearestSlot, shownAt, type Slot } from '../lib/reorder';
  import Icon from './Icon.svelte';
  import Modal from './Modal.svelte';
  import NoteEditor from './NoteEditor.svelte';
  import RowItem from './RowItem.svelte';

  let {
    entries,
    selectedId,
    view,
    onOpen,
    onMore,
    send,
  }: {
    entries: SetEntry[];
    selectedId: string | null;
    view: LibraryView;
    onOpen: (row: Row) => void;
    onMore: (row: Row) => void;
    send: (action: Action) => void;
  } = $props();

  type Note = SetEntry & { type: 'Note' };

  /** The note whose actions are open, and the note being edited. */
  let acting = $state<Note | null>(null);
  let editing = $state<Note | null>(null);

  const itemId = (entry: SetEntry) => (entry.type === 'Note' ? entry.item_id : entry.row.item_id);
  const label = (entry: SetEntry) => (entry.type === 'Note' ? entry.text : entry.row.title);
  const key = (entry: SetEntry, i: number) => itemId(entry) ?? `entry-${i}`;

  /** The first piece, which Start opens. */
  const first = $derived(
    entries.find((entry): entry is SetEntry & { type: 'Piece' } => entry.type === 'Piece')?.row ??
      null,
  );

  /** How long a tile is held to lift it (the library's long press), and how far a press may move before it is a scroll. */
  const LONG_PRESS_MS = 500;
  const SLOP_PX = 10;
  /** A tile held this near the window's top or foot scrolls the page, at most this fast. */
  const EDGE_PX = 96;
  const EDGE_PX_PER_MS = 0.9;

  let grid = $state<HTMLOListElement>();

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

  const order = $derived(entries.map(key).join('\n'));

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
    const entry = entries[from];
    const id = entry === undefined ? null : itemId(entry);
    if (id === null) return;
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
    if (!event.isPrimary || event.button > 0 || entries.length < 2) return;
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
    send({ type: 'MoveSetItemTo', item_id: id, index: to });
  }

  function cancel(): void {
    pressEnd();
    if (drag?.dropped === undefined) drag = null;
  }

  /** The app's Back (Escape, the browser's Back) during a drag ends it, the tile back in its place: true says it did. */
  export function back(): boolean {
    if (drag === null || drag.dropped !== undefined) return false;
    drag = null;
    return true;
  }

  /** The control the keyboard was on when it moved its tile: the grid moves the tile in the page, which drops focus. */
  let focused: HTMLElement | null = null;

  /** Moves an entry one place; Ctrl + ← and → do it from the keyboard, two hidden buttons for a screen reader. */
  function step(i: number, delta: -1 | 1): void {
    const entry = entries[i];
    const item_id = entry === undefined ? null : itemId(entry);
    if (item_id === null || entries[i + delta] === undefined) return;
    focused = document.activeElement as HTMLElement | null;
    send({ type: 'MoveSetItem', item_id, delta });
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

  /** A piece, numbered by where it shows during a drag. */
  function numbered(row: Row, i: number): Row {
    if (moving === null || row.position === null) return row;
    return { ...row, position: row.position - i + shownAt(i, moving.from, moving.to) };
  }
</script>

{#if entries.length === 0}
  <div class="empty">
    <h2>{t('set_empty')}</h2>
    <p class="muted">{t('set_empty_detail')}</p>
    <button type="button" class="primary" onclick={() => send({ type: 'OpenAddPicker' })}>
      {t('set_add_pieces')}
    </button>
  </div>
{:else}
  <div class="set-tools">
    {#if first !== null}
      {@const row = first}
      <button
        type="button"
        class="primary"
        onclick={() =>
          send({
            type: 'OpenPdf',
            relative_path: row.relative_path,
            note_key: row.note_key,
            item_id: row.item_id,
          })}
      >
        <Icon name="play" />{t('web_set_start')}
      </button>
    {/if}
  </div>
  <!-- An open set is always the grid of its pages, whatever the library's layout. -->
  <ol class="grid" class:relaxed={view === 'Relaxed'} bind:this={grid}>
    {#each entries as entry, i (key(entry, i))}
      <li
        animate:reorder
        class:dragged={moving !== null && moving.dropped === undefined && moving.from === i}
        class:room={moving !== null}
        class:settling={moving?.dropped !== undefined && moving.from === i}
        style:transform={shift(i)}
      >
        {#if entry.type === 'Piece'}
          {@const row = numbered(entry.row, i)}
          <RowItem
            {row}
            view={view === 'List' ? 'Grid' : view}
            selected={selectedId === row.selection_id}
            onOpen={() => onOpen(row)}
            onMore={() => onMore(row)}
          />
        {:else}
          <button type="button" class="note" onclick={() => (acting = entry)}>
            <Icon name="note" />
            <span>{entry.text}</span>
          </button>
        {/if}
        {#if i > 0}
          <button
            type="button"
            class="sr"
            tabindex="-1"
            aria-label={t('set_move_up', label(entry))}
            onclick={() => step(i, -1)}
          ></button>
        {/if}
        {#if i < entries.length - 1}
          <button
            type="button"
            class="sr"
            tabindex="-1"
            aria-label={t('set_move_down', label(entry))}
            onclick={() => step(i, 1)}
          ></button>
        {/if}
      </li>
    {/each}
  </ol>
{/if}

<svelte:window
  onpointermove={pointerMove}
  onpointerup={pointerUp}
  onpointercancel={cancel}
  onscroll={follow}
/>

<Modal open={acting !== null} title={t('note_edit')} onClose={() => (acting = null)}>
  {#if acting !== null}
    {@const note = acting}
    <p class="quote">{note.text}</p>
    <div class="actions">
      <button
        type="button"
        class="text"
        onclick={() => {
          const id = note.item_id;
          acting = null;
          send({ type: 'RemoveSetItem', item_id: id });
        }}
      >
        {t('score_remove_from_set')}
      </button>
      <button
        type="button"
        class="primary"
        onclick={() => {
          const chosen = note;
          acting = null;
          editing = chosen;
        }}
      >
        {t('note_edit')}
      </button>
    </div>
  {/if}
</Modal>

{#if editing !== null}
  {@const note = editing}
  <NoteEditor
    title={t('note_edit')}
    text={note.text}
    onClose={() => (editing = null)}
    onSave={(text) => {
      editing = null;
      send({ type: 'EditNote', item_id: note.item_id, text });
    }}
  />
{/if}

<style>
  .empty {
    display: grid;
    justify-items: center;
    gap: var(--space-s);
    padding: var(--space-l) 0;
    text-align: center;
  }
  .empty h2,
  .empty p {
    margin: 0;
  }
  .empty h2 {
    font-size: var(--text-m);
  }
  .empty .primary {
    align-self: auto;
    margin-top: var(--space-s);
  }
  ol {
    margin: 0;
    padding: 0;
    list-style: none;
  }
  .set-tools {
    display: flex;
    align-items: center;
    justify-content: flex-end;
    gap: var(--space-s);
  }
  .set-tools .primary {
    display: inline-flex;
    align-items: center;
    gap: var(--space-xs);
  }
  .set-tools :global(svg) {
    width: 20px;
    height: 20px;
  }
  .grid {
    position: relative;
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(150px, 1fr));
    gap: 20px var(--space-m);
  }
  .grid.relaxed {
    grid-template-columns: repeat(auto-fill, minmax(176px, 1fr));
  }
  .grid li {
    position: relative;
    border-radius: var(--radius);
    user-select: none;
    -webkit-user-select: none;
    -webkit-touch-callout: none;
    transition-property: scale, box-shadow;
    transition-duration: var(--motion-medium);
    transition-timing-function: var(--ease-emphasized);
  }
  .grid .note {
    height: 100%;
  }
  /* While a tile is held, the others glide to make room (Medium, emphasized); the held one follows the pointer, lifted
     (scale and a shadow), and once dropped glides onto its slot (Short). Without the class the new order puts them in
     place at once. */
  .grid li.room {
    transition-property: scale, box-shadow, transform;
  }
  .grid li.dragged {
    z-index: 1;
    scale: 1.04;
    background: var(--surface);
    box-shadow: 0 2px 8px rgb(0 0 0 / 0.25);
    cursor: grabbing;
    transition-property: scale, box-shadow;
  }
  .grid li.settling {
    z-index: 1;
    transition-duration: var(--motion-short);
  }
  @media (prefers-reduced-motion: reduce) {
    .grid li {
      transition: none;
    }
  }
  .note {
    box-sizing: border-box;
    display: flex;
    align-items: flex-start;
    gap: var(--space-m);
    width: 100%;
    height: 100%;
    min-height: 64px;
    padding: var(--space-m);
    border: none;
    border-radius: var(--radius);
    background: var(--accent-soft);
    color: var(--text);
    font: inherit;
    text-align: start;
    white-space: pre-wrap;
    overflow-wrap: anywhere;
    cursor: pointer;
  }
  .quote {
    margin: 0;
    white-space: pre-wrap;
    overflow-wrap: anywhere;
  }
</style>
