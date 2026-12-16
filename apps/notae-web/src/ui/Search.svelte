<script lang="ts">
  // Search: the field, the scope chips and the results, each with the words around its match. A
  // chosen result's details open over Search, which stays as it was under them.
  import { onDestroy, untrack } from 'svelte';
  import type { Action, Row, SearchScope, Snapshot } from '../lib/core/types';
  import { t } from '../lib/i18n';
  import type { StringKey } from '../lib/strings.gen';
  import Banner from './Banner.svelte';
  import Details from './Details.svelte';
  import Icon from './Icon.svelte';

  let { snapshot, send }: { snapshot: Snapshot; send: (action: Action) => void } = $props();

  /** The chips in the Android app's order. */
  const SCOPES: [SearchScope, StringKey][] = [
    ['Everything', 'search_scope_all'],
    ['Titles', 'search_scope_titles'],
    ['Composers', 'search_scope_composers'],
    ['Text', 'search_scope_lyrics'],
    ['Tags', 'search_scope_tags'],
  ];

  // The field keeps what is typed; a snapshot answering an older keystroke must not undo a newer one.
  let query = $state(untrack(() => snapshot.search.query));
  let field = $state<HTMLInputElement>();
  const over = $derived(snapshot.details_over_search && snapshot.selection !== null);

  // The keyboard goes to the field when Search opens and when a result's details close.
  $effect(() => {
    if (!over) field?.focus();
  });

  /** How long typing must pause before the core searches: one search for a quick word, not one per key (#166). */
  const SEARCH_DELAY_MS = 120;
  let waiting: ReturnType<typeof setTimeout> | undefined;

  // Keys still waiting when Search closes are not searched for.
  onDestroy(() => clearTimeout(waiting));

  /** The field changed to [next]: searched for after a pause, or at once when it was cleared. */
  function changed(next: string): void {
    query = next;
    clearTimeout(waiting);
    const search = () => send({ type: 'SearchChanged', query: next });
    if (next === '') search();
    else waiting = setTimeout(search, SEARCH_DELAY_MS);
  }

  const byline = (row: Row) =>
    [row.number, row.composer].filter((part) => part !== null).join(' · ');
</script>

<main class="search" inert={over}>
  <div class="bar">
    <button
      type="button"
      class="icon"
      aria-label={t('details_back')}
      onclick={() => send({ type: 'CloseSearch' })}
    >
      <Icon name="back" />
    </button>
    <input
      bind:this={field}
      type="search"
      value={query}
      placeholder={t('search_placeholder')}
      aria-label={t('search_placeholder')}
      oninput={(event) => changed(event.currentTarget.value)}
    />
    {#if query !== ''}
      <button type="button" class="icon" aria-label={t('search_clear')} onclick={() => changed('')}>
        <Icon name="close" />
      </button>
    {/if}
  </div>
  <Banner banner={snapshot.banner} {send} />
  <div class="chips">
    {#each SCOPES as [scope, label] (scope)}
      <button
        type="button"
        class="chip"
        aria-pressed={snapshot.search.scope === scope}
        onclick={() => send({ type: 'SearchScopeChanged', scope })}
      >
        {t(label)}
      </button>
    {/each}
  </div>
  {#if query === ''}
    <div class="empty">
      <h2>{t('search_empty_title')}</h2>
      <p class="muted">{t('search_empty_detail')}</p>
    </div>
  {:else if snapshot.rows.length === 0}
    <div class="empty">
      <h2>{t('search_no_results_title')}</h2>
      <p class="muted">{t('search_no_results_detail')}</p>
    </div>
  {:else}
    <ul>
      {#each snapshot.rows as row (row.selection_id)}
        <li>
          <button
            type="button"
            class="result"
            onclick={() => send({ type: 'SearchResultChosen', note_key: row.note_key })}
          >
            <span class="title">{row.title}</span>
            {#if row.snippet !== null && row.snippet.hit !== ''}
              <span class="line">
                {row.snippet.before}<mark>{row.snippet.hit}</mark>{row.snippet.after}
              </span>
            {:else if byline(row) !== ''}
              <span class="line">{byline(row)}</span>
            {/if}
          </button>
        </li>
      {/each}
    </ul>
  {/if}
</main>
{#if over && snapshot.selection !== null}
  <div class="over">
    <Details selection={snapshot.selection} {send} />
  </div>
{/if}

<style>
  .search {
    box-sizing: border-box;
    display: grid;
    align-content: start;
    gap: var(--space-m);
    max-width: 48rem;
    min-height: 100dvh;
    margin: 0 auto;
    padding: var(--space-s) var(--space-m) var(--space-l);
  }
  input {
    flex: 1;
    min-width: 0;
    min-height: 48px;
    box-sizing: border-box;
    padding: 0 var(--space-m);
    border: none;
    border-radius: var(--radius);
    background: var(--field);
    color: var(--text);
    font: inherit;
  }
  .chips {
    display: flex;
    gap: var(--space-s);
    overflow-x: auto;
  }
  .chip {
    flex: none;
    min-height: 40px;
    padding: 0 var(--space-m);
    border: 1px solid var(--line);
    border-radius: 20px;
    background: none;
    color: var(--text);
    font: inherit;
    cursor: pointer;
  }
  .chip[aria-pressed='true'] {
    border-color: var(--accent-soft);
    background: var(--accent-soft);
    font-weight: 600;
  }
  .empty {
    padding: var(--space-l) 0;
    text-align: center;
  }
  .empty h2 {
    margin: 0 0 var(--space-s);
    font-size: var(--text-m);
  }
  .empty p {
    margin: 0;
  }
  ul {
    margin: 0;
    padding: 0;
    list-style: none;
  }
  .result {
    box-sizing: border-box;
    display: grid;
    gap: var(--space-xs);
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
  .title {
    font-weight: 600;
  }
  .line {
    overflow: hidden;
    color: var(--text-muted);
    font-size: var(--text-s);
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  mark {
    background: none;
    color: var(--accent);
    font-weight: 700;
  }
</style>
