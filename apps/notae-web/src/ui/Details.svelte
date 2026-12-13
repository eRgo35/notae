<script lang="ts">
  // The chosen score (DetailsScreen.kt): its first page, its number, title and composer with the
  // star, Open score, Add to set and Edit details, in a set Remove from set, its score note and in
  // a set its set note, then its tags and file and what is wrong with it; the previous and next
  // scores, and Back.
  import type { Action, Selection } from '../lib/core/types';
  import { rowStatusText } from '../lib/format';
  import { t } from '../lib/i18n';
  import Icon from './Icon.svelte';
  import NoteEditor from './NoteEditor.svelte';
  import Thumb from './Thumb.svelte';

  let {
    selection,
    send,
    setName = null,
  }: {
    selection: Selection;
    send: (action: Action) => void;
    /** The open set's name, when the score was chosen in a set. */
    setName?: string | null;
  } = $props();

  /** The note being edited: the score's or, in a set, the piece's set note. */
  let editing = $state<'score' | 'set' | null>(null);

  let region = $state<HTMLElement>();
  const row = $derived(selection.row);
  const status = $derived(rowStatusText(row.status));

  // The keyboard goes to the details when they open.
  $effect(() => region?.focus());
</script>

<section class="details" aria-label={t('score_details')} tabindex="-1" bind:this={region}>
  <div class="bar">
    <button
      type="button"
      class="icon"
      aria-label={t('details_back')}
      onclick={() => send({ type: 'ClearSelection' })}
    >
      <Icon name="back" />
    </button>
    <span class="steps">
      <button
        type="button"
        class="text"
        disabled={selection.previous === null}
        onclick={() =>
          selection.previous !== null &&
          send({ type: 'SelectScore', selection_id: selection.previous })}
      >
        {t('details_previous')}
      </button>
      <button
        type="button"
        class="text"
        disabled={selection.next === null}
        onclick={() =>
          selection.next !== null && send({ type: 'SelectScore', selection_id: selection.next })}
      >
        {t('details_next')}
      </button>
    </span>
  </div>
  <div class="page"><Thumb name={row.thumbnail} /></div>
  <div class="headline">
    <div class="names">
      {#if row.number !== null}<p class="number">{t('details_number', row.number)}</p>{/if}
      <h2>{row.title}</h2>
      {#if row.composer !== null}<p class="muted">{row.composer}</p>{/if}
    </div>
    <button
      type="button"
      class="icon star"
      aria-pressed={row.favorite}
      aria-label={t(row.favorite ? 'score_remove_favorite' : 'score_add_favorite')}
      onclick={() => send({ type: 'ToggleFavorite', note_key: row.note_key })}
    >
      <Icon name={row.favorite ? 'star-filled' : 'star'} />
    </button>
  </div>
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
    {t('score_open')}
  </button>
  <div class="tools">
    <button
      type="button"
      class="tonal"
      onclick={() => send({ type: 'AddToSet', note_key: row.note_key })}
    >
      <Icon name="sets" />{t('score_add_to_set')}
    </button>
    <button
      type="button"
      class="tonal"
      onclick={() => send({ type: 'EditMetadata', note_key: row.note_key })}
    >
      <Icon name="edit" />{t('score_edit_details')}
    </button>
    {#if row.item_id !== null}
      {@const item_id = row.item_id}
      <button type="button" class="tonal" onclick={() => send({ type: 'RemoveSetItem', item_id })}>
        <Icon name="delete" />{t('score_remove_from_set')}
      </button>
    {/if}
  </div>
  <section class="note" aria-label={t('score_note')}>
    <h3>{t('score_note')}</h3>
    {#if row.score_note !== null}<p class="text">{row.score_note}</p>{/if}
    <button type="button" class="text" onclick={() => (editing = 'score')}>
      {row.score_note === null ? t('add_score_note') : t('note_edit')}
    </button>
  </section>
  {#if row.item_id !== null}
    {@const name = t('set_note_in', setName ?? '')}
    <section class="note" aria-label={name}>
      <h3>{name}</h3>
      {#if row.set_note !== null}<p class="text">{row.set_note}</p>{/if}
      <button type="button" class="text" onclick={() => (editing = 'set')}>
        {row.set_note === null ? t('add_set_note') : t('note_edit')}
      </button>
    </section>
  {/if}
  <dl>
    <dt>{t('details_title')}</dt>
    <dd>{row.title}</dd>
    <dt>{t('details_composer')}</dt>
    <dd>{row.composer ?? ''}</dd>
    <dt>{t('details_tags')}</dt>
    <dd>{row.tags.join(', ')}</dd>
    <dt>{t('details_file')}</dt>
    <dd>
      {row.relative_path}
      {#if status !== ''}<span class="status" class:error={row.missing}>{status}</span>{/if}
    </dd>
  </dl>
</section>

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
    title={t('set_note_in', setName ?? '')}
    text={row.set_note ?? ''}
    onClose={() => (editing = null)}
    onSave={(text) => {
      editing = null;
      send({ type: 'SaveSetNote', item_id, text });
    }}
  />
{/if}

<style>
  .details {
    box-sizing: border-box;
    display: grid;
    align-content: start;
    gap: var(--space-l);
    padding: var(--space-m);
    border-radius: var(--radius);
    background: var(--surface);
  }
  .steps {
    display: flex;
    flex-wrap: wrap;
    justify-content: flex-end;
    margin-inline-start: auto;
  }
  .steps button.text {
    padding: 0 var(--space-s);
  }
  button.text:disabled {
    color: var(--text-muted);
    cursor: default;
  }
  .page {
    justify-self: center;
    width: 160px;
    aspect-ratio: 1 / 1.3;
    overflow: hidden;
    border-radius: var(--radius);
    background: var(--field);
  }
  .headline {
    display: flex;
    align-items: flex-start;
    gap: var(--space-s);
  }
  .names {
    flex: 1;
    display: grid;
    gap: var(--space-xs);
    min-width: 0;
  }
  .star[aria-pressed='true'] {
    color: var(--accent);
  }
  .tools {
    display: flex;
    flex-wrap: wrap;
    gap: var(--space-s);
  }
  .note {
    display: grid;
    gap: var(--space-xs);
  }
  .note h3 {
    margin: 0;
    color: var(--text-muted);
    font-size: var(--text-s);
    font-weight: 600;
  }
  .note .text {
    margin: 0;
    white-space: pre-wrap;
    overflow-wrap: anywhere;
  }
  .note button.text {
    justify-self: start;
    padding: 0;
  }
  .headline p,
  h2 {
    margin: 0;
  }
  h2 {
    font-size: var(--text-l);
    overflow-wrap: anywhere;
  }
  .number {
    color: var(--accent);
    font-size: var(--text-s);
    font-weight: 600;
  }
  dl {
    display: grid;
    grid-template-columns: minmax(6rem, auto) 1fr;
    gap: var(--space-s) var(--space-m);
    margin: 0;
  }
  dt {
    color: var(--text-muted);
  }
  dd {
    margin: 0;
    overflow-wrap: anywhere;
  }
  .status {
    display: block;
    color: var(--text-muted);
    font-size: var(--text-s);
  }
  .status.error {
    color: var(--error);
  }
</style>
