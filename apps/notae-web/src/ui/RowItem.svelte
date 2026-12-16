<script lang="ts">
  // One score in the library, as a line (Compact), a card with the top half of its first page (Normal) or with the
  // whole page (Relaxed): its number, title and composer. A tap selects it, a double tap opens it.
  import type { LibraryView, Row } from '../lib/core/types';
  import { t } from '../lib/i18n';
  import Icon from './Icon.svelte';
  import Thumb from './Thumb.svelte';

  let {
    row,
    view,
    selected,
    onSelect,
    onOpen,
  }: {
    row: Row;
    view: LibraryView;
    selected: boolean;
    onSelect: () => void;
    onOpen?: () => void;
  } = $props();

  const byline = $derived(
    [
      row.number,
      row.missing ? t('score_missing') : row.composer,
      row.just_opened ? t('just_opened') : null,
    ]
      .filter((part) => part !== null)
      .join(' · '),
  );
</script>

<button
  type="button"
  class="row"
  data-selection-id={row.selection_id}
  class:card={view !== 'List'}
  class:relaxed={view === 'Relaxed'}
  class:missing={row.missing}
  aria-current={selected ? 'true' : undefined}
  onclick={onSelect}
  ondblclick={onOpen}
>
  <span class="thumb"><Thumb name={row.thumbnail} /></span>
  <span class="text">
    <span class="title">
      {row.title}
      {#if row.favorite}
        <span class="mark">
          <Icon name="star-filled" /><span class="sr">{t('section_favorites')}</span>
        </span>
      {/if}
      {#if row.set_note !== null}
        <span class="mark"><Icon name="note" /><span class="sr">{t('has_set_note')}</span></span>
      {/if}
    </span>
    {#if byline !== ''}<span class="byline">{byline}</span>{/if}
  </span>
</button>

<style>
  .row {
    box-sizing: border-box;
    display: flex;
    align-items: center;
    gap: var(--space-m);
    width: 100%;
    min-height: 64px;
    padding: var(--space-s) var(--space-m);
    border: none;
    border-radius: var(--radius);
    background: none;
    color: var(--text);
    font: inherit;
    text-align: start;
    cursor: pointer;
  }
  /* Inside the score's own box, which clips what is drawn outside it (Library.svelte, content-visibility). */
  .row:focus-visible {
    outline-offset: -2px;
  }
  .row[aria-current='true'] {
    background: var(--accent-soft);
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
    display: grid;
    gap: var(--space-xs);
    min-width: 0;
  }
  .title {
    font-weight: 600;
    /* The language's own hyphenation first (the page's `lang` follows the app); a break anywhere only when a word still does not fit. */
    hyphens: auto;
    overflow-wrap: anywhere;
  }
  .mark {
    display: inline-flex;
    vertical-align: -3px;
    color: var(--accent);
  }
  .mark :global(svg) {
    width: 16px;
    height: 16px;
  }
  .byline {
    color: var(--text-muted);
    font-size: var(--text-s);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .missing .byline {
    color: var(--error);
  }
  .card {
    flex-direction: column;
    align-items: stretch;
    height: 100%;
    padding: var(--space-s);
    background: var(--surface);
  }
  /* Normal: the top half of the page (Android's SCORE_CARD_ASPECT / 2); Relaxed: the whole page. */
  .card .thumb {
    width: 100%;
    aspect-ratio: 1 / 0.65;
    border-radius: var(--space-s);
    box-shadow: inset 0 0 0 1px var(--line);
  }
  .relaxed .thumb {
    aspect-ratio: 1 / 1.3;
  }
  .relaxed .thumb :global(img) {
    object-fit: contain;
  }
  .card .text {
    padding: 0 var(--space-xs) var(--space-xs);
  }
</style>
