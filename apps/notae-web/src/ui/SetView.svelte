<script lang="ts">
  // An open set (T4, LibraryScreen.kt and ReorderList.kt): Start, which opens its first piece, and its options (Sort
  // by number, Sort by title); then its pieces and text notes as numbered rows, each dragged in place by its handle. A
  // piece shows its details, a note offers Edit note and Remove from set. In reorder mode the rows also have Move up
  // and Move down, for the keyboard. An empty set offers Add pieces.
  import type { Action, SetEntry } from '../lib/core/types';
  import { t } from '../lib/i18n';
  import { glide } from '../lib/motion';
  import { dropIndex } from '../lib/reorder';
  import Icon from './Icon.svelte';
  import Modal from './Modal.svelte';
  import NoteEditor from './NoteEditor.svelte';
  import RowItem from './RowItem.svelte';

  let {
    setId,
    entries,
    reordering,
    selectedId,
    send,
  }: {
    setId: string;
    entries: SetEntry[];
    reordering: boolean;
    selectedId: string | null;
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
  let options = $state<HTMLDialogElement>();

  function sortSet(by: 'Number' | 'Title'): void {
    options?.close();
    send({ type: 'SortSet', set_id: setId, by });
  }

  /**
   * The row being dragged by its handle: where it started, how far the pointer has moved, one row's pitch. Dropped,
   * it holds the order it was dropped on ([dropped]) until the core's new order arrives.
   */
  let drag = $state<{
    id: string;
    from: number;
    startY: number;
    dy: number;
    pitch: number;
    dropped?: string;
  } | null>(null);

  const order = $derived(entries.map(key).join('\n'));

  /**
   * The drag in progress, or the drop the core has not answered yet: once the new order arrives, every row is where it
   * shows, so the room the rows made and the dropped row's offset go in the same update as the new order.
   */
  const moving = $derived(
    drag !== null && (drag.dropped === undefined || drag.dropped === order) ? drag : null,
  );
  $effect(() => {
    if (drag?.dropped !== undefined && drag.dropped !== order) drag = null;
  });

  function dragStart(event: PointerEvent, id: string, from: number) {
    if (event.button !== 0) return;
    const handle = event.currentTarget as HTMLElement;
    const row = handle.closest('li');
    if (row === null) return;
    try {
      handle.setPointerCapture(event.pointerId);
    } catch {
      // No such active pointer (a synthetic event): the drag still follows the events it gets.
    }
    const gap = parseFloat(getComputedStyle(row.parentElement ?? row).rowGap) || 0;
    drag = {
      id,
      from,
      startY: event.clientY,
      dy: 0,
      pitch: row.getBoundingClientRect().height + gap,
    };
  }

  /**
   * Where a row is drawn: the dragged one under the pointer, at once (its lift, .dragged, comes over Medium); the rows
   * between its place and where it would land one row the other way, making room (.room glides them, Medium).
   */
  function lift(id: string | null, i: number): string | null {
    if (moving === null) return null;
    if (moving.id === id) return `translateY(${moving.dy}px)`;
    const to = dropIndex(moving.from, moving.dy, moving.pitch, entries.length);
    if (i > moving.from && i <= to) return `translateY(${-moving.pitch}px)`;
    if (i < moving.from && i >= to) return `translateY(${moving.pitch}px)`;
    return null;
  }

  /**
   * A row glides from its old place to its new one when the set changes order (a drop, Move up or down, Sort set:
   * W4, Medium); glide() honours less motion.
   */
  function reorder(node: Element, { from }: { from: DOMRect; to: DOMRect }) {
    glide(new Map([[node, from]]));
    return { duration: 0 };
  }

  function dragMove(event: PointerEvent) {
    if (drag !== null && drag.dropped === undefined) drag.dy = event.clientY - drag.startY;
  }

  /** The app's Back (Escape, the browser's Back) during a drag ends it, the row back in its place: true says it did. */
  export function back(): boolean {
    if (drag === null || drag.dropped !== undefined) return false;
    drag = null;
    return true;
  }

  function cancel() {
    if (drag?.dropped === undefined) drag = null;
  }

  function dragEnd(event: PointerEvent) {
    if (drag === null || drag.dropped !== undefined) return;
    const { id, from, pitch } = drag;
    const index = dropIndex(from, event.clientY - drag.startY, pitch, entries.length);
    if (index === from) {
      drag = null;
      return;
    }
    // The row glides onto the slot it lands on and waits there with the others for the new order: no jump back first.
    drag.dy = (index - from) * pitch;
    drag.dropped = order;
    send({ type: 'MoveSetItemTo', item_id: id, index });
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
{:else if reordering}
  <ol class="reorder">
    {#each entries as entry, i (key(entry, i))}
      {@const item_id = itemId(entry)}
      <li
        animate:reorder
        class:dragged={drag !== null && drag.dropped === undefined && drag.id === item_id}
        class:room={moving !== null}
        class:settling={moving?.dropped !== undefined && moving.id === item_id}
        style:transform={lift(item_id, i)}
      >
        <span class="position">{i + 1}</span>
        <span class="label">{label(entry)}</span>
        {#if item_id !== null}
          <button
            type="button"
            class="icon handle"
            tabindex="-1"
            aria-label={t('set_drag', label(entry))}
            onpointerdown={(event) => dragStart(event, item_id, i)}
            onpointermove={dragMove}
            onpointerup={dragEnd}
            onpointercancel={cancel}
          >
            <Icon name="drag" />
          </button>
          <button
            type="button"
            class="icon"
            disabled={i === 0}
            aria-label={t('set_move_up', label(entry))}
            onclick={() => send({ type: 'MoveSetItem', item_id, delta: -1 })}
          >
            <Icon name="up" />
          </button>
          <button
            type="button"
            class="icon"
            disabled={i === entries.length - 1}
            aria-label={t('set_move_down', label(entry))}
            onclick={() => send({ type: 'MoveSetItem', item_id, delta: 1 })}
          >
            <Icon name="down" />
          </button>
        {/if}
      </li>
    {/each}
  </ol>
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
    <button
      type="button"
      class="icon"
      aria-label={t('set_options')}
      title={t('set_options')}
      onclick={() => options?.showModal()}
    >
      <Icon name="more" />
    </button>
  </div>
  <ol class="rows">
    {#each entries as entry, i (key(entry, i))}
      {@const item_id = itemId(entry)}
      <li
        animate:reorder
        class:dragged={drag !== null && drag.dropped === undefined && drag.id === item_id}
        class:room={moving !== null}
        class:settling={moving?.dropped !== undefined && moving.id === item_id}
        style:transform={lift(item_id, i)}
      >
        <span class="position" aria-hidden="true">{i + 1}</span>
        {#if entry.type === 'Piece'}
          <RowItem
            row={entry.row}
            view="List"
            selected={selectedId === entry.row.selection_id}
            onSelect={() => send({ type: 'SelectScore', selection_id: entry.row.selection_id })}
          />
        {:else}
          <button type="button" class="note" onclick={() => (acting = entry)}>
            <Icon name="note" />
            <span>{entry.text}</span>
          </button>
        {/if}
        {#if item_id !== null}
          <button
            type="button"
            class="icon handle"
            tabindex="-1"
            aria-label={t('set_drag', label(entry))}
            onpointerdown={(event) => dragStart(event, item_id, i)}
            onpointermove={dragMove}
            onpointerup={dragEnd}
            onpointercancel={cancel}
          >
            <Icon name="drag" />
          </button>
        {/if}
      </li>
    {/each}
  </ol>
{/if}

<dialog bind:this={options} aria-labelledby="set-options-title">
  <h2 id="set-options-title">{t('set_options')}</h2>
  <div class="menu">
    <button
      type="button"
      class="tonal"
      disabled={entries.length < 2}
      onclick={() => sortSet('Number')}
    >
      <Icon name="reorder" />{t('set_sort_number')}
    </button>
    <button
      type="button"
      class="tonal"
      disabled={entries.length < 2}
      onclick={() => sortSet('Title')}
    >
      <Icon name="reorder" />{t('set_sort_title')}
    </button>
  </div>
  <div class="actions">
    <button type="button" class="text" onclick={() => options?.close()}>{t('set_cancel')}</button>
  </div>
</dialog>

<Modal open={acting !== null} title={t('note_edit')} onClose={() => (acting = null)}>
  {#if acting !== null}
    {@const note = acting}
    <p class="quote">{note.text}</p>
    <div class="actions">
      <button
        type="button"
        class="text"
        onclick={() => {
          acting = null;
          send({ type: 'RemoveSetItem', item_id: note.item_id });
        }}
      >
        {t('score_remove_from_set')}
      </button>
      <button
        type="button"
        class="primary"
        onclick={() => {
          acting = null;
          editing = note;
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
  /* The set's rows (T4): numbered, one surface, a line between them. */
  .rows {
    display: grid;
    padding: var(--space-xs) 0;
    border-radius: 20px;
    background: var(--surface);
  }
  .rows li {
    display: flex;
    align-items: center;
    gap: var(--space-xs);
    padding-inline: var(--space-s);
    border-radius: var(--radius);
    background: var(--surface);
  }
  .rows li + li {
    box-shadow: 0 -1px 0 var(--line);
  }
  .rows li > :global(.row),
  .rows .note {
    flex: 1;
    min-width: 0;
  }
  .rows .position {
    min-width: 28px;
    text-align: center;
  }
  .rows .note {
    background: none;
  }
  .rows li.dragged {
    position: relative;
    z-index: 1;
    box-shadow: 0 4px 12px rgb(0 0 0 / 0.25);
  }
  /* The dragged row lifts (W4: scale 1.02 and a shadow, Medium); only those move, its place follows the pointer. */
  .rows li,
  .reorder li {
    transition-property: scale, box-shadow;
    transition-duration: var(--motion-medium);
    transition-timing-function: var(--ease-emphasized);
  }
  .rows li.dragged,
  .reorder li.dragged {
    scale: 1.02;
  }
  /* While a row is dragged, the others glide to make room (Medium, emphasized); the dragged row follows the pointer, and
     once dropped glides onto its slot (Short). Without the class the new order puts them in place at once. */
  .rows li.room,
  .reorder li.room {
    transition-property: scale, box-shadow, transform;
  }
  .rows li.dragged,
  .reorder li.dragged {
    transition-property: scale, box-shadow;
  }
  .rows li.settling,
  .reorder li.settling {
    position: relative;
    z-index: 1;
    transition-duration: var(--motion-short);
  }
  @media (prefers-reduced-motion: reduce) {
    .rows li,
    .reorder li {
      transition: none;
    }
  }
  .menu {
    display: grid;
    gap: var(--space-s);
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
  .reorder {
    display: grid;
    gap: var(--space-xs);
  }
  .reorder li {
    display: flex;
    align-items: center;
    gap: var(--space-s);
    min-height: 56px;
    padding-inline-start: var(--space-m);
    border-radius: var(--radius);
    background: var(--surface);
  }
  .position {
    min-width: 2ch;
    color: var(--text-muted);
  }
  .label {
    flex: 1;
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .reorder li.dragged {
    position: relative;
    z-index: 1;
    background: var(--accent-soft);
    box-shadow: 0 2px 8px rgb(0 0 0 / 0.25);
  }
  .handle {
    touch-action: none;
    cursor: grab;
  }
  .dragged .handle {
    cursor: grabbing;
  }
  .icon:disabled {
    opacity: 0.4;
    cursor: default;
  }
  .quote {
    margin: 0;
    white-space: pre-wrap;
    overflow-wrap: anywhere;
  }
</style>
