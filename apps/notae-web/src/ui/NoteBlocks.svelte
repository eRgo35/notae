<script lang="ts">
  // A score's notes (DetailsScreen.kt `NoteBlock`, ViewerScreen.kt `NotesContent`): its score note
  // and, in a set, its set note, each with Add or Edit, which opens the note editor. Saving blank
  // text clears a note.
  import type { Action, Row } from '../lib/core/types';
  import { t } from '../lib/i18n';
  import NoteEditor from './NoteEditor.svelte';

  let { row, setName, send }: { row: Row; setName: string | null; send: (action: Action) => void } =
    $props();

  let editing = $state<'score' | 'set' | null>(null);
  const setTitle = $derived(t('set_note_in', setName ?? ''));
</script>

<section class="note" aria-label={t('score_note')}>
  <h3>{t('score_note')}</h3>
  {#if row.score_note !== null}<p class="text">{row.score_note}</p>{/if}
  <button type="button" class="text" onclick={() => (editing = 'score')}>
    {row.score_note === null ? t('add_score_note') : t('note_edit')}
  </button>
</section>
{#if row.item_id !== null}
  <section class="note" aria-label={setTitle}>
    <h3>{setTitle}</h3>
    {#if row.set_note !== null}<p class="text">{row.set_note}</p>{/if}
    <button type="button" class="text" onclick={() => (editing = 'set')}>
      {row.set_note === null ? t('add_set_note') : t('note_edit')}
    </button>
  </section>
{/if}

{#if editing === 'score'}
  <NoteEditor
    title={t('score_note')}
    text={row.score_note ?? ''}
    onClose={() => (editing = null)}
    onSave={(text) => {
      editing = null;
      send({ type: 'SaveScoreNote', note_key: row.note_key, text });
    }}
  />
{:else if editing === 'set' && row.item_id !== null}
  {@const item_id = row.item_id}
  <NoteEditor
    title={setTitle}
    text={row.set_note ?? ''}
    onClose={() => (editing = null)}
    onSave={(text) => {
      editing = null;
      send({ type: 'SaveSetNote', item_id, text });
    }}
  />
{/if}

<style>
  .note {
    display: grid;
    gap: var(--space-xs);
  }
  h3 {
    margin: 0;
    color: var(--text-muted);
    font-size: var(--text-s);
    font-weight: 600;
  }
  p.text {
    margin: 0;
    white-space: pre-wrap;
    overflow-wrap: anywhere;
  }
  button.text {
    justify-self: start;
    padding: 0;
  }
</style>
