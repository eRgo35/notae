<script lang="ts">
  // One score in the library, as a card (grid) or a line (list): the page's place, its number,
  // title and composer. A tap selects it.
  import type { LibraryView, Row } from '../lib/core/types';
  import { t } from '../lib/i18n';

  let {
    row,
    view,
    selected,
    onSelect,
  }: { row: Row; view: LibraryView; selected: boolean; onSelect: () => void } = $props();

  const byline = $derived(
    [row.number, row.missing ? t('score_missing') : row.composer]
      .filter((part) => part !== null)
      .join(' · '),
  );
</script>

<button
  type="button"
  class="row"
  data-selection-id={row.selection_id}
  class:card={view === 'Grid'}
  class:missing={row.missing}
  aria-current={selected ? 'true' : undefined}
  onclick={onSelect}
>
  <!-- The page's thumbnail goes here (Task 11). -->
  <span class="thumb"></span>
  <span class="text">
    <span class="title">{row.title}</span>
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
  .row[aria-current='true'] {
    background: var(--accent-soft);
  }
  .thumb {
    flex: none;
    width: 36px;
    aspect-ratio: 3 / 4;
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
    overflow-wrap: anywhere;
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
  .card .thumb {
    width: 100%;
  }
  .card .text {
    padding: 0 var(--space-xs) var(--space-xs);
  }
</style>
