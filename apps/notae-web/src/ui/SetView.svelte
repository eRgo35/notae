<script lang="ts">
  // An open set (LibraryScreen.kt and ReorderList.kt): its pieces and text notes in order. A piece
  // shows its details, a note offers Edit note and Remove from set. In reorder mode the entries are
  // a list with Move up and Move down. An empty set offers Add pieces.
  import type { Action, LibraryView, SetEntry } from '../lib/core/types';
  import { t } from '../lib/i18n';
  import Icon from './Icon.svelte';
  import Modal from './Modal.svelte';
  import NoteEditor from './NoteEditor.svelte';
  import RowItem from './RowItem.svelte';

  let {
    entries,
    view,
    reordering,
    selectedId,
    send,
  }: {
    entries: SetEntry[];
    view: LibraryView;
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
      <li>
        <span class="position">{i + 1}</span>
        <span class="label">{label(entry)}</span>
        {#if item_id !== null}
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
  <ul class:grid={view === 'Grid'}>
    {#each entries as entry, i (key(entry, i))}
      <li>
        {#if entry.type === 'Piece'}
          <RowItem
            row={entry.row}
            {view}
            selected={selectedId === entry.row.selection_id}
            onSelect={() => send({ type: 'SelectScore', selection_id: entry.row.selection_id })}
          />
        {:else}
          <button type="button" class="note" onclick={() => (acting = entry)}>
            <Icon name="note" />
            <span>{entry.text}</span>
          </button>
        {/if}
      </li>
    {/each}
  </ul>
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
  ul,
  ol {
    margin: 0;
    padding: 0;
    list-style: none;
  }
  ul.grid {
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(9rem, 1fr));
    gap: var(--space-m);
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
