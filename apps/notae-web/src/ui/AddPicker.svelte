<script lang="ts">
  // The open set's add picker (AddToSet.kt): Pieces, searched across every field, each with its add
  // or remove button and "already in this set"; or a text note added at the end. Done closes it.
  import { untrack } from 'svelte';
  import type { Action, AddPicker } from '../lib/core/types';
  import { t, tp } from '../lib/i18n';
  import Icon from './Icon.svelte';
  import Modal from './Modal.svelte';
  import Thumb from './Thumb.svelte';

  let { picker, send }: { picker: AddPicker; send: (action: Action) => void } = $props();

  let tab = $state<'pieces' | 'note'>('pieces');
  // The field keeps what is typed; a snapshot answering an older keystroke must not undo a newer one.
  let query = $state(untrack(() => picker.query));
  let note = $state('');

  function search(next: string): void {
    query = next;
    send({ type: 'AddPickerSearch', query: next });
  }

  function addNote(event: SubmitEvent): void {
    event.preventDefault();
    if (note.trim() === '') return;
    send({ type: 'AddNote', text: note });
  }

  const close = () => send({ type: 'CloseAddPicker' });
</script>

<Modal open title={t('set_add_pieces')} onClose={close} wide>
  <div class="tabs" role="tablist">
    <button
      type="button"
      role="tab"
      aria-selected={tab === 'pieces'}
      onclick={() => (tab = 'pieces')}
    >
      {t('picker_title')}
    </button>
    <button type="button" role="tab" aria-selected={tab === 'note'} onclick={() => (tab = 'note')}>
      {t('note_tab')}
    </button>
  </div>
  {#if tab === 'pieces'}
    <input
      class="field"
      type="search"
      value={query}
      placeholder={t('search_placeholder')}
      aria-label={t('search_placeholder')}
      oninput={(event) => search(event.currentTarget.value)}
    />
    <ul>
      {#each picker.rows as row (row.note_key)}
        {@const name = row.number === null ? row.title : `${row.number} ${row.title}`}
        <li>
          <span class="thumb"><Thumb name={row.thumbnail} /></span>
          <span class="text">
            <span class="title">{row.title}</span>
            <span class="muted small">
              {[row.number, row.composer, row.in_set && !row.added ? t('picker_in_set') : null]
                .filter((part) => part !== null)
                .join(' · ')}
            </span>
          </span>
          <button
            type="button"
            class="icon"
            class:added={row.added}
            aria-pressed={row.added}
            aria-label={t(row.added ? 'picker_remove' : 'picker_add', name)}
            onclick={() => send({ type: 'ToggleAddPickerPiece', note_key: row.note_key })}
          >
            <Icon name={row.added ? 'check' : 'add'} />
          </button>
        </li>
      {/each}
    </ul>
    {#if picker.added > 0}
      <p class="muted" role="status">{tp('picker_added', picker.added)}</p>
    {/if}
    <div class="actions">
      <button type="button" class="primary" onclick={close}>{t('picker_done')}</button>
    </div>
  {:else}
    <form onsubmit={addNote}>
      <label class="labelled">
        <span>{t('note_field')}</span>
        <textarea class="field" rows="4" bind:value={note}></textarea>
      </label>
      <p class="muted small">{t('note_added_at_end')}</p>
      <div class="actions">
        <button type="button" class="text" onclick={close}>{t('set_cancel')}</button>
        <button type="submit" class="primary" disabled={note.trim() === ''}>
          {t('note_add')}
        </button>
      </div>
    </form>
  {/if}
</Modal>

<style>
  .tabs {
    display: flex;
    gap: var(--space-s);
  }
  [role='tab'] {
    flex: 1;
    min-height: 48px;
    border: none;
    border-bottom: 2px solid transparent;
    background: none;
    color: var(--text-muted);
    font: inherit;
    font-weight: 600;
    cursor: pointer;
  }
  [role='tab'][aria-selected='true'] {
    border-bottom-color: var(--accent);
    color: var(--text);
  }
  ul {
    display: grid;
    max-height: 50dvh;
    margin: 0;
    padding: 0;
    overflow: auto;
    list-style: none;
  }
  li {
    display: flex;
    align-items: center;
    gap: var(--space-m);
    min-height: 64px;
  }
  .thumb {
    flex: none;
    width: 36px;
    aspect-ratio: 3 / 4;
    overflow: hidden;
    border-radius: var(--space-xs);
    background: var(--field);
  }
  .text {
    flex: 1;
    display: grid;
    min-width: 0;
  }
  .title {
    font-weight: 600;
    overflow-wrap: anywhere;
  }
  .small {
    font-size: var(--text-s);
  }
  .added {
    color: var(--accent);
  }
  p {
    margin: 0;
  }
  form {
    display: grid;
    gap: var(--space-m);
  }
  button.primary:disabled {
    opacity: 0.5;
    cursor: default;
  }
</style>
