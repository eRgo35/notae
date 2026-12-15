<script module lang="ts">
  import type { Snapshot as Shown } from '../lib/core/types';

  /**
   * The snapshot the library shows once [next] came, [kept] being the one it showed: [next] while the library is on
   * screen; [kept] under Search, Settings, Licenses and an open score, as it was when it was last seen; none without a
   * library.
   */
  export function keptLibrary(kept: Shown | null, next: Shown): Shown | null {
    if (next.screen.type === 'Loading' || next.screen.type === 'Setup') return null;
    return next.screen.type === 'Library' && next.viewer === null ? next : kept;
  }
</script>

<script lang="ts">
  // The library: the sections (a side panel in a wide window, a bottom bar in a narrow one), the
  // section's title and count, Search, the grid or list switch, the Library sheet and Settings, the
  // banner, and the section's content: the scores, under the headings of the library's sections
  // when it has any; the sets; or an open set with its tools. The chosen score's details sit beside
  // the list in a wide window and over it in a narrow one.
  import type { Action, LibrarySection, Row, Snapshot } from '../lib/core/types';
  import { subtitleText, titleText } from '../lib/format';
  import { t } from '../lib/i18n';
  import { orientation } from '../lib/orientation.svelte';
  import type { StringKey } from '../lib/strings.gen';
  import Banner from './Banner.svelte';
  import ComposerChip from './ComposerChip.svelte';
  import Details from './Details.svelte';
  import Icon from './Icon.svelte';
  import RowItem from './RowItem.svelte';
  import Sections from './Sections.svelte';
  import SetCards from './SetCards.svelte';
  import SetView from './SetView.svelte';
  import ShareSetDialog from './ShareSetDialog.svelte';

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
  const roomyQuery = matchMedia('(min-width: 1280px)');
  let wide = $state(wideQuery.matches);
  let roomy = $state(roomyQuery.matches);
  $effect(() => {
    const changed = () => {
      wide = wideQuery.matches;
      roomy = roomyQuery.matches;
    };
    wideQuery.addEventListener('change', changed);
    roomyQuery.addEventListener('change', changed);
    return () => {
      wideQuery.removeEventListener('change', changed);
      roomyQuery.removeEventListener('change', changed);
    };
  });

  const key = $derived(snapshot.section_key);
  const inSets = $derived(key === 'sets');
  const setId = $derived(key.startsWith('set:') ? key.slice('set:'.length) : null);
  const setName = $derived(snapshot.title.type === 'Set' ? snapshot.title.name : null);
  const pieces = $derived(snapshot.set_entries.some((entry) => entry.type === 'Piece'));
  const hasDrawings = $derived(
    snapshot.set_cards.some((card) => card.id === setId && card.has_drawings),
  );
  const showsComposers = $derived(
    (key === 'all' || key.startsWith('composer:')) && snapshot.composers.length > 0,
  );
  let sharing = $state(false);

  /** LibraryScreen.kt `EmptyState`: the section's empty title and detail. */
  const EMPTY: Partial<Record<string, [StringKey, StringKey]>> = {
    all: ['library_empty_all', 'web_library_empty_detail'],
    recent: ['library_empty_recent', 'library_empty_recent_detail'],
    favorites: ['library_empty_favorites', 'library_empty_favorites_detail'],
    sets: ['library_empty_sets', 'library_empty_sets_detail'],
  };
  const empty = $derived<[StringKey, StringKey]>(
    EMPTY[key] ?? ['library_empty_composer', 'library_empty_composer_detail'],
  );

  const view = $derived(snapshot.layout.library_view);
  const selection = $derived(snapshot.selection);
  const selectedId = $derived(selection?.row.selection_id ?? null);

  const sidebar = $derived(wide && (selection === null || roomy));
  const collapsed = $derived(
    orientation.portrait
      ? snapshot.layout.sidebar_collapsed_portrait
      : snapshot.layout.sidebar_collapsed_landscape,
  );
  const rail = $derived(sidebar && collapsed);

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

  /**
   * How many scores a section draws in one task: a long section comes in parts, a task each, so it does not hold the
   * page (#166).
   */
  const ROWS_PER_TASK = 150;
  /** How many of the section [key]'s scores are drawn; a new section starts again from its first part. */
  let grown = $state<{ key: string; count: number } | null>(null);
  const drawnRows = $derived(grown?.key === key ? grown.count : ROWS_PER_TASK);
  $effect(() => {
    // The section drawn now is the one a later return to another starts again from.
    if (grown?.key !== key) grown = { key, count: drawnRows };
    if (drawnRows >= snapshot.rows.length) return;
    const next = { key, count: drawnRows + ROWS_PER_TASK };
    const later = setTimeout(() => (grown = next), 0);
    return () => clearTimeout(later);
  });
  /** [groups], cut after their first drawnRows scores. */
  const shownGroups = $derived.by(() => {
    if (drawnRows >= snapshot.rows.length) return groups;
    let left = drawnRows;
    const cut: Group[] = [];
    for (const group of groups) {
      if (left <= 0) break;
      cut.push({ ...group, rows: group.rows.slice(0, left) });
      left -= group.rows.length;
    }
    return cut;
  });

  let searchButton = $state<HTMLButtonElement>();
  let rows = $state<HTMLDivElement>();
  /** The score whose details were open last, to give the keyboard back to when they close. */
  let lastSelected: string | null = null;

  $effect(() => {
    if (fromSearch) searchButton?.focus();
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

<div class="library" class:sidebar class:rail class:split={wide && selection !== null}>
  {#if !wide || selection === null || roomy}
    <div class="sections" inert={!wide && selection !== null}>
      {#if wide}
        <button
          type="button"
          class="icon toggle"
          aria-expanded={!collapsed}
          aria-label={collapsed ? t('library_show_sidebar') : t('library_hide_sidebar')}
          onclick={() =>
            send({
              type: 'SetSidebarCollapsed',
              portrait: orientation.portrait,
              collapsed: !collapsed,
            })}
        >
          <Icon name={collapsed ? 'panel-left-open' : 'panel-left-close'} />
        </button>
      {/if}
      <Sections {snapshot} {send} {rail} />
    </div>
  {/if}
  <main class="list" inert={!wide && selection !== null}>
    <header class="bar">
      {#if setId !== null}
        <button
          type="button"
          class="icon"
          aria-label={t('set_back')}
          onclick={() => send({ type: 'SelectSection', key: 'sets' })}
        >
          <Icon name="back" />
        </button>
      {/if}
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
      {#if !inSets && !snapshot.reordering}
        <button
          type="button"
          class="icon"
          aria-label={t(view === 'List' ? 'library_grid_view' : 'library_list_view')}
          onclick={() => send({ type: 'SetLibraryView', view: view === 'List' ? 'Grid' : 'List' })}
        >
          <Icon name={view === 'List' ? 'grid' : 'list'} />
        </button>
      {/if}
      <button type="button" class="icon" aria-label={t('web_library')} onclick={onLibrary}>
        <Icon name="library" />
      </button>
      <button
        type="button"
        class="icon"
        aria-label={t('screen_settings')}
        onclick={() => send({ type: 'OpenSettings' })}
      >
        <Icon name="settings" />
      </button>
    </header>
    {#if setId !== null && snapshot.set_notes !== null && snapshot.set_notes !== ''}
      <p class="description">{snapshot.set_notes}</p>
    {/if}
    {#if showsComposers}
      <div class="tools"><ComposerChip {snapshot} {send} /></div>
    {/if}
    {#if inSets && snapshot.set_cards.length > 0}
      <div class="tools">
        <button type="button" class="tonal" onclick={() => send({ type: 'NewSet' })}>
          <Icon name="add" />{t('library_new_set')}
        </button>
      </div>
    {/if}
    {#if setId !== null}
      {@const set_id = setId}
      <div class="tools">
        {#if snapshot.reordering}
          <button type="button" class="primary" onclick={() => send({ type: 'ReorderFinished' })}>
            {t('picker_done')}
          </button>
        {:else}
          <button type="button" class="tonal" onclick={() => send({ type: 'OpenAddPicker' })}>
            <Icon name="add" />{t('set_add')}
          </button>
          {#if snapshot.set_entries.length >= 2}
            <button type="button" class="tonal" onclick={() => send({ type: 'ReorderStarted' })}>
              <Icon name="reorder" />{t('set_reorder')}
            </button>
          {/if}
          {#if pieces}
            <button type="button" class="tonal" onclick={() => (sharing = true)}>
              <Icon name="share" />{t('share_set')}
            </button>
          {/if}
          <button type="button" class="tonal" onclick={() => send({ type: 'EditSet', set_id })}>
            <Icon name="edit" />{t('set_edit')}
          </button>
        {/if}
      </div>
    {/if}
    <Banner banner={snapshot.banner} {send} />
    {#if setId !== null}
      <SetView
        entries={snapshot.set_entries}
        {view}
        reordering={snapshot.reordering}
        {selectedId}
        {send}
      />
    {:else if inSets && snapshot.set_cards.length > 0}
      <SetCards cards={snapshot.set_cards} {send} />
    {:else if (inSets && snapshot.set_cards.length === 0) || snapshot.rows.length === 0}
      <div class="empty">
        {#if key === 'all' && snapshot.banner.busy}
          <h2>{t('library_scanning')}</h2>
          <p class="muted">{t('library_scanning_detail')}</p>
        {:else}
          <h2>{t(empty[0])}</h2>
          <p class="muted">{t(empty[1])}</p>
          {#if inSets}
            <button type="button" class="primary" onclick={() => send({ type: 'NewSet' })}>
              {t('library_new_set')}
            </button>
          {/if}
        {/if}
      </div>
    {:else}
      <div class="groups" bind:this={rows}>
        {#each shownGroups as group (group.section?.from)}
          {#if group.heading !== null}<h2>{group.heading}</h2>{/if}
          <ul class:grid={view !== 'List'}>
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
    {/if}
  </main>
  {#if selection !== null}
    <div class={wide ? 'beside' : 'over'}>
      <Details {selection} {send} {setName} />
    </div>
  {/if}
</div>

{#if sharing && setId !== null}
  <ShareSetDialog {setId} {hasDrawings} {send} onClose={() => (sharing = false)} />
{/if}

<style>
  .library {
    box-sizing: border-box;
    min-height: 100dvh;
    padding: var(--space-s) var(--space-m) var(--space-l);
  }
  /* A narrow window keeps the foot of the list clear of the bottom bar. */
  @media (max-width: 959.98px) {
    .library {
      padding-bottom: calc(88px + env(safe-area-inset-bottom));
    }
  }
  .library.sidebar,
  .library.split {
    display: grid;
    gap: var(--space-l);
  }
  .library.sidebar {
    grid-template-columns: var(--sidebar) minmax(0, 1fr);
  }
  .library.split {
    grid-template-columns: minmax(0, 1fr) var(--wide-details);
  }
  .library.sidebar.split {
    grid-template-columns: var(--sidebar) minmax(0, 1fr) var(--wide-details);
  }
  .library.rail {
    grid-template-columns: var(--rail) minmax(0, 1fr);
  }
  .library.rail.split {
    grid-template-columns: var(--rail) minmax(0, 1fr) var(--wide-details);
  }
  .toggle {
    margin-bottom: var(--space-xs);
  }
  .library.sidebar .sections {
    position: sticky;
    top: var(--space-s);
    align-self: start;
    padding-top: 64px;
  }
  .tools {
    display: flex;
    flex-wrap: wrap;
    gap: var(--space-s);
  }
  .description {
    margin: 0;
    white-space: pre-wrap;
    overflow-wrap: anywhere;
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
    display: grid;
    justify-items: center;
    gap: var(--space-s);
    padding: var(--space-l) 0;
    text-align: center;
  }
  .empty .primary {
    align-self: auto;
    margin-top: var(--space-s);
  }
  .empty h2 {
    margin: 0;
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
  /* A score out of view costs no style or layout work; it keeps the room it last took (#166). */
  li {
    content-visibility: auto;
    contain-intrinsic-size: auto 64px;
  }
  ul.grid li {
    contain-intrinsic-size: auto 18rem;
  }
  .beside {
    position: sticky;
    top: var(--space-s);
    align-self: start;
    max-height: calc(100dvh - 2 * var(--space-s));
    overflow: auto;
  }
</style>
