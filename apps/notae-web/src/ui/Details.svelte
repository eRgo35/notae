<script lang="ts">
  // The chosen score, read-only: its first page, its number, title, composer, tags and file, what
  // is wrong with it, Open score, the previous and next scores, and Back.
  import type { Action, Selection } from '../lib/core/types';
  import { rowStatusText } from '../lib/format';
  import { t } from '../lib/i18n';
  import Icon from './Icon.svelte';
  import Thumb from './Thumb.svelte';

  let { selection, send }: { selection: Selection; send: (action: Action) => void } = $props();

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
    {#if row.number !== null}<p class="number">{t('details_number', row.number)}</p>{/if}
    <h2>{row.title}</h2>
    {#if row.composer !== null}<p class="muted">{row.composer}</p>{/if}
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
    display: grid;
    gap: var(--space-xs);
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
