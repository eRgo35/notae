<script lang="ts">
  // An open set (T4, LibraryScreen.kt and SetGridDrag.kt): Start, which opens its first piece; then its pieces and text
  // notes as the numbered grid of its pages. A tile held, or dragged with a mouse, is moved to its place in the set right
  // there. A piece shows its details, a note offers Edit note and Remove from set. An empty set offers Add pieces.
  import type { Action, LibraryView, Row, SetEntry } from '../lib/core/types';
  import { t } from '../lib/i18n';
  import { tileDrag } from '../lib/tileDrag.svelte';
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

  /** A tile held, or dragged with a mouse, moves to its place in the set. */
  const tiles = tileDrag({
    ids: () => entries.map(key),
    canMove: (id) => entries.some((entry) => itemId(entry) === id),
    drop: (item_id, index) => send({ type: 'MoveSetItemTo', item_id, index }),
    step: (item_id, delta) => send({ type: 'MoveSetItem', item_id, delta }),
  });
  const { step, shift, reorder, list } = tiles;

  /** The app's Back (Escape, the browser's Back) during a drag ends it, the tile back in its place: true says it did. */
  export function back(): boolean {
    return tiles.back();
  }

  /** A piece, numbered by where it shows during a drag. */
  function numbered(row: Row, i: number): Row {
    if (!tiles.moving || row.position === null) return row;
    return { ...row, position: row.position - i + tiles.shownAt(i) };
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
  <ol class="grid" class:relaxed={view === 'Relaxed'} {@attach list}>
    {#each entries as entry, i (key(entry, i))}
      <li
        animate:reorder
        class="tile"
        class:dragged={tiles.dragged(i)}
        class:room={tiles.moving}
        class:settling={tiles.settling(i)}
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
  .grid .note {
    height: 100%;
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
