<script lang="ts">
  // The library: its title and count, Search, the grid or list switch and the Library sheet, the
  // banner, and the scores, under the headings of the library's sections when it has any. The
  // chosen score's details sit beside the list in a wide window and over it in a narrow one.
  import { untrack } from 'svelte';
  import type { Action, LibrarySection, Row, Snapshot } from '../lib/core/types';
  import { subtitleText, titleText } from '../lib/format';
  import { t } from '../lib/i18n';
  import Banner from './Banner.svelte';
  import Details from './Details.svelte';
  import Icon from './Icon.svelte';
  import RowItem from './RowItem.svelte';

  let {
    snapshot,
    send,
    onLibrary,
    fromSearch = false,
  }: {
    snapshot: Snapshot;
    send: (action: Action) => void;
    onLibrary: () => void;
    /** Search just closed: the keyboard goes back to the Search button. */
    fromSearch?: boolean;
  } = $props();

  const wideQuery = matchMedia('(min-width: 960px)');
  let wide = $state(wideQuery.matches);
  $effect(() => {
    const changed = () => (wide = wideQuery.matches);
    wideQuery.addEventListener('change', changed);
    return () => wideQuery.removeEventListener('change', changed);
  });

  const view = $derived(snapshot.layout.library_view);
  const selection = $derived(snapshot.selection);
  const selectedId = $derived(selection?.row.selection_id ?? null);

  type Group = { section: LibrarySection | null; heading: string | null; rows: Row[] };

  /**
   * ScoreItems.kt `scoreGroups`: [rows] cut into the [sections] that have any, the scores outside every section last,
   * under Other. The core lists them in this order already; each section is still gathered whole, as a search's hits
   * can show here for a moment. One group without a heading when no score is in a section.
   */
  function scoreGroups(rows: Row[], sections: LibrarySection[]): Group[] {
    const within = ({ number }: Row, { from, to }: LibrarySection) =>
      number !== null && /^\d+$/.test(number) && from <= Number(number) && Number(number) <= to;
    const named = sections
      .map((section) => ({
        section,
        heading: section.name,
        rows: rows.filter((row) => within(row, section)),
      }))
      .filter((group) => group.rows.length > 0);
    if (named.length === 0) return [{ section: null, heading: null, rows }];
    const others = rows.filter((row) => !sections.some((section) => within(row, section)));
    return others.length > 0
      ? [...named, { section: null, heading: t('section_other'), rows: others }]
      : named;
  }

  // All scores and a composer's come sorted by number; other lists have their own order.
  const byNumber = $derived(
    snapshot.section_key === 'all' || snapshot.section_key.startsWith('composer:'),
  );
  const groups = $derived(
    scoreGroups(snapshot.rows, byNumber ? (snapshot.library_layout?.sections ?? []) : []),
  );

  let searchButton = $state<HTMLButtonElement>();
  let rows = $state<HTMLDivElement>();
  /** The score whose details were open last, to give the keyboard back to when they close. */
  let lastSelected: string | null = null;

  $effect(() => {
    if (untrack(() => fromSearch)) searchButton?.focus();
  });

  $effect(() => {
    if (selectedId !== null) {
      lastSelected = selectedId;
      // Beside the details the grid has fewer columns: the score moves, and stays in view.
      rows
        ?.querySelector<HTMLElement>(`[data-selection-id="${selectedId}"]`)
        ?.scrollIntoView({ block: 'nearest' });
    } else if (lastSelected !== null) {
      rows?.querySelector<HTMLElement>(`[data-selection-id="${lastSelected}"]`)?.focus();
      lastSelected = null;
    }
  });
</script>

<div class="library" class:split={wide && selection !== null}>
  <main class="list" inert={!wide && selection !== null}>
    <header class="bar">
      <div class="heading">
        <h1>{titleText(snapshot.title)}</h1>
        <p class="muted">{subtitleText(snapshot.subtitle)}</p>
      </div>
      <button
        bind:this={searchButton}
        type="button"
        class="icon"
        aria-label={t('screen_search')}
        onclick={() => send({ type: 'OpenSearch' })}
      >
        <Icon name="search" />
      </button>
      <button
        type="button"
        class="icon"
        aria-label={t(view === 'List' ? 'library_grid_view' : 'library_list_view')}
        onclick={() => send({ type: 'SetLibraryView', view: view === 'List' ? 'Grid' : 'List' })}
      >
        <Icon name={view === 'List' ? 'grid' : 'list'} />
      </button>
      <button type="button" class="icon" aria-label={t('web_library')} onclick={onLibrary}>
        <Icon name="library" />
      </button>
    </header>
    <Banner banner={snapshot.banner} {send} />
    {#if snapshot.rows.length === 0}
      <div class="empty">
        {#if snapshot.banner.busy}
          <h2>{t('library_scanning')}</h2>
          <p class="muted">{t('library_scanning_detail')}</p>
        {:else}
          <h2>{t('library_empty_all')}</h2>
          <p class="muted">{t('web_library_empty_detail')}</p>
        {/if}
      </div>
    {/if}
    <div class="groups" bind:this={rows}>
      {#each groups as group (group.section?.from)}
        {#if group.heading !== null}<h2>{group.heading}</h2>{/if}
        <ul class:grid={view === 'Grid'}>
          {#each group.rows as row (row.selection_id)}
            <li>
              <RowItem
                {row}
                {view}
                selected={selection?.row.selection_id === row.selection_id}
                onSelect={() => send({ type: 'SelectScore', selection_id: row.selection_id })}
              />
            </li>
          {/each}
        </ul>
      {/each}
    </div>
  </main>
  {#if selection !== null}
    <div class={wide ? 'beside' : 'over'}>
      <Details {selection} {send} />
    </div>
  {/if}
</div>

<style>
  .library {
    box-sizing: border-box;
    min-height: 100dvh;
    padding: var(--space-s) var(--space-m) var(--space-l);
  }
  .split {
    display: grid;
    grid-template-columns: minmax(0, 1fr) var(--wide-details);
    gap: var(--space-l);
  }
  .list {
    display: grid;
    align-content: start;
    gap: var(--space-m);
    min-width: 0;
  }
  .heading {
    flex: 1;
    min-width: 0;
  }
  h1 {
    margin: 0;
    font-size: var(--text-l);
  }
  .heading p {
    margin: 0;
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
  .groups h2 {
    margin: var(--space-l) 0 var(--space-s);
    color: var(--accent);
    font-size: 1rem;
    overflow-wrap: anywhere;
    /* Two lines at most, as on Android. */
    display: -webkit-box;
    overflow: hidden;
    -webkit-box-orient: vertical;
    -webkit-line-clamp: 2;
    line-clamp: 2;
  }
  .groups h2:first-child {
    margin-top: 0;
  }
  ul {
    margin: 0;
    padding: 0;
    list-style: none;
  }
  ul.grid {
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(9rem, 1fr));
    gap: var(--space-m);
  }
  .beside {
    position: sticky;
    top: var(--space-s);
    align-self: start;
    max-height: calc(100dvh - 2 * var(--space-s));
    overflow: auto;
  }
</style>
