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
  // The library (W1, #157): the sidebar that folds into a rail in a wide window, the sections' bottom bar in a narrow
  // one; the top bar with the one search field, where the large title comes once it scrolls away; the section's
  // large title and count, the filter row, the banner, and the section's content: the scores in one of the three
  // layouts, under the headings of the library's sections when it has any; the sets; or an open set with its tools.
  // A tap on a score opens it; its ⋮ shows its details in a sheet. A long press, Ctrl-click or ⌘-click picks scores (Selection.svelte), and
  // Select in the ⋮ next to search (LibraryMenu.svelte) starts the picking with none picked.
  import { flushSync, untrack } from 'svelte';
  import type { Action, LibrarySection, Row, Snapshot } from '../lib/core/types';
  import { subtitleText, titleText } from '../lib/format';
  import { t } from '../lib/i18n';
  import { glide, places } from '../lib/motion';
  import { orientation } from '../lib/orientation.svelte';
  import type { StringKey } from '../lib/strings.gen';
  import Details from './Details.svelte';
  import FilterRow from './FilterRow.svelte';
  import Icon from './Icon.svelte';
  import LibraryMenu from './LibraryMenu.svelte';
  import RowItem from './RowItem.svelte';
  import Sections from './Sections.svelte';
  import Selection from './Selection.svelte';
  import SetCards from './SetCards.svelte';
  import SetView from './SetView.svelte';
  import ShareSetDialog from './ShareSetDialog.svelte';
  import Sidebar from './Sidebar.svelte';

  let {
    snapshot,
    send,
    onLibrary,
    fromSearch = false,
    dir = null,
  }: {
    snapshot: Snapshot;
    send: (action: Action) => void;
    onLibrary: () => void;
    /** Search just closed: the keyboard goes back to the Search button. */
    fromSearch?: boolean;
    /** The library's generation folder, for the details to page through the chosen score. */
    dir?: string | null;
  } = $props();

  const wideQuery = matchMedia('(min-width: 960px)');
  let wide = $state(wideQuery.matches);
  $effect(() => {
    const changed = () => {
      wide = wideQuery.matches;
    };
    wideQuery.addEventListener('change', changed);
    return () => {
      wideQuery.removeEventListener('change', changed);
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
  let sharing = $state(false);
  /**
   * Export sets in the ⋮ was chosen among these sets: how it went shows here, as Settings shows it (the core clears
   * the last one as the export starts).
   */
  let exported = $state(false);
  $effect.pre(() => {
    void key;
    exported = false;
  });
  const exportStatus = $derived(exported ? snapshot.settings.export : null);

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

  /**
   * The scores picked by a long press, Ctrl/⌘-click or Shift-click, by selection id (Selection.kt `SelectionState`),
   * in a list of scores: not among the sets or in a set. Picking lasts while a picked score is still shown, and a new
   * section starts without picks. [anchor] is where a Shift-click's range starts; [lastPicked] the score the keyboard
   * goes back to when the picking ends. [choosing]: Select in the ⋮ started the picking, which then lasts with none
   * picked until Back or an action of the bar ends it.
   */
  let picks = $state.raw<ReadonlySet<string>>(new Set());
  let choosing = $state(false);
  let anchor: string | null = null;
  let lastPicked: string | null = null;
  const pickable = $derived(!inSets && setId === null);
  const picked = $derived(
    pickable && picks.size > 0 ? snapshot.rows.filter((row) => picks.has(row.selection_id)) : [],
  );
  const selecting = $derived(picked.length > 0 || (pickable && choosing));
  $effect.pre(() => {
    void key;
    picks = new Set();
    choosing = false;
    anchor = null;
    lastPicked = null;
  });
  // Picks whose scores went (a rescan, a sync) are dropped: they would come back with the next pick.
  $effect.pre(() => {
    if (picks.size === picked.length) return;
    picks = new Set(picked.map((row) => row.selection_id));
    if (anchor !== null && !picks.has(anchor)) anchor = null;
  });

  function setPicks(ids: Iterable<string>): void {
    const was = selecting;
    picks = new Set(ids);
    if (picks.size > 0 || choosing || !was) return;
    // The picking ended (Escape or an action of the bar, which goes with it): the keyboard goes back to the list.
    anchor = null;
    if (lastPicked !== null)
      rows?.querySelector<HTMLElement>(`[data-selection-id="${lastPicked}"]`)?.focus();
  }

  /** Ends the picking, however it started; the keyboard goes back to the last picked score, or to the ⋮. */
  function endPicking(): void {
    const was = selecting;
    choosing = false;
    setPicks([]);
    if (!was || lastPicked !== null) return;
    flushSync();
    root?.querySelector<HTMLElement>('header.top button[aria-haspopup="menu"]')?.focus();
  }

  /** Select in the ⋮: the picking starts with none picked, and the keyboard is on All. */
  function startPicking(): void {
    if (selection !== null) send({ type: 'ClearSelection' });
    anchor = null;
    lastPicked = null;
    choosing = true;
    flushSync();
    root?.querySelector<HTMLElement>('main.list [role="checkbox"]')?.focus();
  }

  function pick(row: Row, how: 'toggle' | 'range'): void {
    // Picking starts without the details: the list takes their room.
    if (picks.size === 0 && selection !== null) send({ type: 'ClearSelection' });
    const order = snapshot.rows.map((r) => r.selection_id);
    const from = anchor === null ? -1 : order.indexOf(anchor);
    if (how === 'range' && from >= 0) {
      const to = order.indexOf(row.selection_id);
      const range = order.slice(Math.min(from, to), Math.max(from, to) + 1);
      lastPicked = row.selection_id;
      setPicks([...picks, ...range]);
      return;
    }
    const id = row.selection_id;
    anchor = id;
    if (!picks.has(id)) lastPicked = id;
    setPicks(picks.has(id) ? [...picks].filter((other) => other !== id) : [...picks, id]);
  }

  let root = $state<HTMLElement>();
  let setView = $state<SetView>();
  let setCards = $state<SetCards>();

  /**
   * The app's Back (Escape, the browser's Back), before the core's: a set tile's drag ends, or the picking does; true
   * says one did. Not under another screen or the tour, where the library keeps its picks.
   */
  export function back(): boolean {
    if (root === undefined || root.closest('[inert]') !== null) return false;
    if (setView?.back() === true || setCards?.back() === true) return true;
    if (!selecting) return false;
    endPicking();
    return true;
  }

  /** Select in the details (the keyboard's way in): picking starts with the score, and the keyboard is in the bar. */
  function selectFromDetails(row: Row): void {
    pick(row, 'toggle');
    flushSync();
    root?.querySelector<HTMLElement>('[role="toolbar"] button:not(:disabled)')?.focus();
  }

  /** The details' score, when it is one of the list's and can be picked. */
  const detailsPick = $derived.by(() => {
    const row = selection?.row;
    if (!pickable || row === undefined) return undefined;
    if (!snapshot.rows.some((other) => other.selection_id === row.selection_id)) return undefined;
    return () => selectFromDetails(row);
  });

  /** The details are shown: not while picking, which clears them (the core's answer comes a moment later). */
  const detailsShown = $derived(selection !== null && !selecting);
  const collapsed = $derived(
    orientation.portrait
      ? snapshot.layout.sidebar_collapsed_portrait
      : snapshot.layout.sidebar_collapsed_landscape,
  );
  /**
   * The user unfolded the sidebar the picking had folded; it folds on its own again with the next picking.
   */
  let unfolded = $state(false);
  $effect(() => {
    if (!selecting) unfolded = false;
  });
  /** Folded by the user, or while picking, so the grid has more columns (T3). */
  const rail = $derived(wide && (collapsed || (selecting && !unfolded)));

  function toggleSidebar(): void {
    if (!rail) {
      send({ type: 'SetSidebarCollapsed', portrait: orientation.portrait, collapsed: true });
      return;
    }
    unfolded = true;
    if (collapsed)
      send({ type: 'SetSidebarCollapsed', portrait: orientation.portrait, collapsed: false });
  }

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

  /** The large title scrolled under the top bar, which shows it instead. */
  let titled = $state(false);
  let heading = $state<HTMLElement | null>(null);
  let topBar = $state<HTMLElement>();
  $effect(() => {
    // No large title while picking: Selection's count is in its place.
    if (heading === null || topBar === undefined) return;
    const bar = topBar.offsetHeight;
    const observer = new IntersectionObserver(
      ([entry]) => {
        if (entry !== undefined)
          titled = !entry.isIntersecting && entry.boundingClientRect.top < bar;
      },
      { rootMargin: `-${bar}px 0px 0px 0px` },
    );
    observer.observe(heading);
    return () => observer.disconnect();
  });

  /** The scores' order as last drawn, and whether this update changed it. */
  let drawnOrder = '';
  let reordered = false;
  $effect.pre(() => {
    const order = shownGroups
      .map((group) => group.rows.map((row) => row.selection_id).join('\n'))
      .join('\n\n');
    reordered = drawnOrder !== '' && order !== drawnOrder;
    drawnOrder = order;
  });

  /**
   * A score glides to its new place (W4, Medium, emphasized) only when the scores changed order, and only in the
   * window (glide()). Other moves are not the list's: the rail and a return from another screen move the
   * scores without a new order, and glide() after a press or nothing at all handles them. One that moves further than
   * the window is tall is there at once: it comes from far out of view.
   */
  function reorder(node: Element, { from, to }: { from: DOMRect; to: DOMRect }) {
    const far =
      Math.abs(from.top - to.top) > window.innerHeight ||
      Math.abs(from.left - to.left) > window.innerWidth;
    if (reordered && !far) glide(new Map([[node, from]]));
    return { duration: 0 };
  }

  // The sidebar folding gives the list a new width at once; the scores in view glide
  // from their old places to their new ones (W4), nothing laid out frame by frame. Their old places are taken at the
  // press that led to it, when the page is laid out already: taken as the page changes they would cost a layout of
  // the whole library in that task (#166).
  /**
   * The most scores a list may draw for them to glide: reading the new places lays the whole grid out once more in
   * that frame, which a list of a thousand cannot afford on a slow phone (perf.spec.ts); a longer list jumps.
   */
  const GLIDE_UP_TO = 300;
  let pressed: Map<Element, DOMRect> | null = null;
  const press = () => {
    const tiles = rows?.querySelectorAll('li');
    pressed = tiles === undefined || tiles.length > GLIDE_UP_TO ? null : places(tiles);
  };
  $effect(() => {
    void [rail, selecting];
    untrack(() => {
      const from = pressed;
      pressed = null;
      // A resize observer hears of the list after the next frame's own layout and before its paint: the new places
      // are read then without laying the page out again.
      const list = rows;
      // Null once the list is gone (bind:this), as when a score opens from it.
      if (from === null || !list) return;
      const after = new ResizeObserver(() => {
        after.disconnect();
        glide(from);
      });
      after.observe(list);
    });
  });

  const openScore = (row: Row) =>
    send({
      type: 'OpenPdf',
      relative_path: row.relative_path,
      note_key: row.note_key,
      item_id: row.item_id,
    });

  const showDetails = (row: Row) => send({ type: 'SelectScore', selection_id: row.selection_id });

  /** The score last scrolled into view, and in which list: once each, not again as more of the list is drawn. */
  let scrolledTo: { id: string; list: HTMLElement | undefined } | null = null;
  $effect(() => {
    // A long section comes in parts: a score past the first is scrolled to once its part is drawn.
    void drawnRows;
    if (selectedId !== null) {
      lastSelected = selectedId;
      const list = rows;
      if (scrolledTo?.id === selectedId && scrolledTo.list === list) return;
      const tile = list?.querySelector<HTMLElement>(`[data-selection-id="${selectedId}"]`);
      if (tile === null || tile === undefined) return;
      tile.scrollIntoView({ block: 'nearest' });
      scrolledTo = { id: selectedId, list };
    } else if (lastSelected !== null) {
      scrolledTo = null;
      // Closed by Select, the keyboard stays in the selection's bar.
      if (!untrack(() => selecting))
        rows?.querySelector<HTMLElement>(`[data-selection-id="${lastSelected}"]`)?.focus();
      lastSelected = null;
    }
  });
</script>

<div
  bind:this={root}
  class="library"
  class:wide
  class:rail
  class:selecting
  style:--bar-start={wide ? (rail ? 'var(--rail)' : 'var(--sidebar)') : null}
  onpointerdowncapture={press}
  onkeydowncapture={press}
>
  {#if wide}
    <Sidebar {snapshot} {send} {rail} onToggle={toggleSidebar} inert={detailsShown} />
  {:else if !selecting}
    <div inert={detailsShown}><Sections {snapshot} {send} /></div>
  {/if}
  <main class="list" inert={detailsShown}>
    <header class="top" class:titled bind:this={topBar}>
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
      <button
        bind:this={searchButton}
        type="button"
        class="search-field"
        aria-label={t('screen_search')}
        aria-keyshortcuts="/"
        onclick={() => send({ type: 'OpenSearch' })}
      >
        <Icon name="search" />
        <span class="hint">{t('search_placeholder')}</span>
        <kbd aria-hidden="true">/</kbd>
      </button>
      <span class="bar-title" aria-hidden="true">{titleText(snapshot.title)}</span>
      <button type="button" class="icon" aria-label={t('web_library')} onclick={onLibrary}>
        <Icon name="library" />
      </button>
      {#if setId !== null || !selecting}
        <LibraryMenu
          {snapshot}
          {send}
          settings={!wide}
          setId={setId ?? undefined}
          onSelect={pickable ? startPicking : undefined}
          onExport={inSets
            ? () => {
                exported = true;
                send({ type: 'ExportSets' });
              }
            : undefined}
        />
      {/if}
      {#if setId === null && selecting && !wide}
        <button
          type="button"
          class="icon"
          aria-label={t('screen_settings')}
          onclick={() => send({ type: 'OpenSettings' })}
        >
          <Icon name="settings" />
        </button>
      {/if}
    </header>
    {#if selecting}
      <Selection
        {picked}
        rows={snapshot.rows}
        sets={snapshot.set_cards}
        {send}
        onPicks={setPicks}
        onEnd={endPicking}
      />
    {:else}
      <div class="heading" bind:this={heading}>
        <h1>{titleText(snapshot.title)}</h1>
        <p class="muted">{subtitleText(snapshot.subtitle, snapshot.layout.sets_sort)}</p>
      </div>
    {/if}
    {#if setId !== null && snapshot.set_notes !== null && snapshot.set_notes !== ''}
      <p class="description">{snapshot.set_notes}</p>
    {/if}
    {#if !inSets && !selecting}
      <FilterRow {snapshot} {send} />
    {/if}
    {#if exportStatus !== null}
      <p class="export" class:error={exportStatus.type === 'Failed'} role="status">
        {exportStatus.type === 'Exported'
          ? t('settings_exported')
          : t('settings_export_failed', exportStatus.detail)}
      </p>
    {/if}
    {#if setId !== null && pieces}
      <div class="tools">
        <button type="button" class="tonal" onclick={() => (sharing = true)}>
          <Icon name="share" />{t('share_set')}
        </button>
      </div>
    {/if}
    {#if setId !== null}
      <SetView
        bind:this={setView}
        entries={snapshot.set_entries}
        {selectedId}
        {view}
        onOpen={openScore}
        onMore={showDetails}
        {send}
      />
    {:else if inSets && snapshot.set_cards.length > 0}
      <SetCards
        bind:this={setCards}
        cards={snapshot.set_cards}
        {view}
        archiveCollapsed={snapshot.layout.sets_archive_collapsed}
        {send}
      />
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
          <ul class:grid={view !== 'List'} class:relaxed={view === 'Relaxed'}>
            <!-- A short list's scores glide to their new places when they change order; a long one's are not all
                 measured at each change (#166). -->
            {#if snapshot.rows.length <= GLIDE_UP_TO}
              {#each group.rows as row (row.selection_id)}
                <li animate:reorder>
                  {@render tile(row)}
                </li>
              {/each}
            {:else}
              {#each group.rows as row (row.selection_id)}
                <li>{@render tile(row)}</li>
              {/each}
            {/if}
          </ul>
        {/each}
      </div>
    {/if}
  </main>
  {#if selection !== null && detailsShown}
    <button
      type="button"
      class="scrim"
      tabindex="-1"
      aria-label={t('details_back')}
      onclick={() => send({ type: 'ClearSelection' })}
    ></button>
    <div class="sheet">
      <Details {selection} {send} {setName} {dir} onPick={detailsPick} />
    </div>
  {/if}
</div>

{#snippet tile(row: Row)}
  <RowItem
    {row}
    {view}
    selected={selection?.row.selection_id === row.selection_id}
    onOpen={() => openScore(row)}
    onMore={() => showDetails(row)}
    picked={selecting ? picks.has(row.selection_id) : null}
    onPick={pickable ? (how) => pick(row, how) : undefined}
  />
{/snippet}

<!-- The section's one main action floats in the corner, as Android's: New set, or an open set's Add. -->
{#if (inSets && snapshot.set_cards.length > 0) || (setId !== null && snapshot.set_entries.length > 0)}
  <button
    type="button"
    class="primary fab"
    onclick={() => send({ type: setId === null ? 'NewSet' : 'OpenAddPicker' })}
  >
    <Icon name="add" />{t(setId === null ? 'library_new_set' : 'set_add')}
  </button>
{/if}

{#if sharing && setId !== null}
  <ShareSetDialog {setId} {hasDrawings} {send} onClose={() => (sharing = false)} />
{/if}

<style>
  .library {
    box-sizing: border-box;
    min-height: 100dvh;
    padding: 0 var(--space-m) var(--space-l);
  }
  .library:has(~ .fab) {
    padding-bottom: 104px;
  }
  /* A narrow window keeps the foot of the list clear of the bottom bar, or of the selection's bar. */
  @media (max-width: 959.98px) {
    .library {
      padding-bottom: calc(88px + env(safe-area-inset-bottom));
    }
    .library:has(~ .fab) {
      padding-bottom: calc(152px + env(safe-area-inset-bottom));
    }
  }
  /* The columns change once, at once: the sidebar's own layer and the scores move (W4), never the columns. */
  .library.wide {
    display: grid;
    grid-template-columns: var(--sidebar) minmax(0, 1fr);
    padding: 0;
  }
  .library.wide.rail {
    grid-template-columns: var(--rail) minmax(0, 1fr);
  }
  .wide .list {
    padding: 0 28px var(--space-l);
  }
  /* The selection's bar covers the foot of the list. */
  .wide.selecting .list {
    padding-bottom: 96px;
  }
  .fab {
    position: fixed;
    inset-inline-end: calc(var(--space-l) + env(safe-area-inset-right));
    bottom: calc(var(--space-l) + env(safe-area-inset-bottom));
    z-index: 1;
    display: inline-flex;
    align-items: center;
    gap: var(--space-xs);
    min-height: 56px;
    border-radius: 28px;
    box-shadow: 0 4px 12px rgb(0 0 0 / 0.25);
  }
  /* A narrow window: above the bottom bar. */
  @media (max-width: 959.98px) {
    .fab {
      inset-inline-end: var(--space-m);
      bottom: calc(80px + env(safe-area-inset-bottom));
    }
  }
  .tools {
    display: flex;
    flex-wrap: wrap;
    gap: var(--space-s);
  }
  .export {
    margin: 0;
    color: var(--text-muted);
  }
  .export.error {
    color: var(--error);
  }
  .description {
    margin: 0;
    white-space: pre-wrap;
    overflow-wrap: anywhere;
  }
  /* One column as wide as the list's room, never as wide as its widest row: nothing sizes the page (W1). */
  .list {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    align-content: start;
    gap: var(--space-m);
    min-width: 0;
  }
  /* The top bar: the one search field, the title once the large one has scrolled under it, the Library sheet. */
  .top {
    position: sticky;
    top: 0;
    z-index: 1;
    display: flex;
    align-items: center;
    gap: var(--space-s);
    min-height: 64px;
    background: var(--bg);
  }
  .search-field {
    display: flex;
    flex: 0 1 340px;
    align-items: center;
    gap: var(--space-s);
    min-width: 0;
    height: 40px;
    padding: 0 12px;
    border: none;
    border-radius: 10px;
    background: var(--field);
    color: var(--text-muted);
    font: inherit;
    font-size: var(--text-s);
    text-align: start;
    cursor: text;
  }
  .search-field :global(svg) {
    flex: none;
    width: 20px;
    height: 20px;
  }
  .hint {
    flex: 1;
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  kbd {
    padding: 1px 6px;
    border: 1px solid var(--line);
    border-radius: 5px;
    background: var(--surface);
    font: 0.75rem var(--font);
  }
  /* A key to press only where there is a keyboard. */
  @media (hover: none) {
    kbd {
      display: none;
    }
  }
  .bar-title {
    flex: 1;
    min-width: 0;
    overflow: hidden;
    font-weight: 600;
    text-overflow: ellipsis;
    white-space: nowrap;
    opacity: 0;
    transform: translateY(8px);
    transition:
      opacity var(--motion-short) var(--ease-standard),
      transform var(--motion-short) var(--ease-standard);
  }
  .titled .bar-title {
    opacity: 1;
    transform: none;
  }
  .heading {
    display: flex;
    flex-wrap: wrap;
    align-items: baseline;
    gap: 0 10px;
    margin: var(--space-s) 0 0;
  }
  h1 {
    margin: 0;
    font-size: 1.625rem;
    font-weight: 650;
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
    grid-template-columns: repeat(auto-fill, minmax(150px, 1fr));
    gap: 20px var(--space-m);
  }
  ul.grid.relaxed {
    grid-template-columns: repeat(auto-fill, minmax(176px, 1fr));
  }
  /* A score out of view costs no style or layout work; it keeps the room it last took (#166). */
  li {
    position: relative;
    content-visibility: auto;
    contain-intrinsic-size: auto 64px;
  }
  ul.grid li {
    contain-intrinsic-size: auto 11rem;
  }
  ul.grid.relaxed li {
    contain-intrinsic-size: auto 18rem;
  }
  /* The details are a sheet at most 640 px wide, over a scrim, sliding up (W4, Medium). */
  .scrim {
    position: fixed;
    inset: 0;
    z-index: 2;
    padding: 0;
    border: none;
    background: var(--scrim);
    animation: fade-in var(--motion-short) linear both;
  }
  .sheet {
    position: fixed;
    inset: auto 0 0;
    z-index: 2;
    box-sizing: border-box;
    width: min(640px, 100%);
    max-height: 90dvh;
    margin: 0 auto;
    overflow: auto;
    border-radius: 28px 28px 0 0;
    background: var(--surface);
    animation: sheet-in var(--motion-medium) var(--ease-emphasized) both;
  }
  @keyframes sheet-in {
    from {
      transform: translateY(100%);
    }
  }
  @keyframes fade-in {
    from {
      opacity: 0;
    }
  }
  /*
   * The large title moves and scales with the scroll into the bar (W4): it shrinks toward its start and fades over
   * the first 56 px, and the bar's title comes in over the next part, both tied to the page's scroll. Without
   * scroll-driven animations, or with less motion, the bar's title swaps in at the threshold instead (.titled).
   */
  @media (prefers-reduced-motion: no-preference) {
    @supports (animation-timeline: scroll()) {
      h1 {
        transform-origin: 0 100%;
        animation: title-away linear both;
        animation-timeline: scroll(root block);
        animation-range: 0 56px;
      }
      .bar-title,
      .titled .bar-title {
        transition: none;
        animation: title-in linear both;
        animation-timeline: scroll(root block);
        animation-range: 32px 72px;
      }
    }
  }
  @keyframes title-away {
    to {
      opacity: 0;
      transform: translateY(-8px) scale(0.7);
    }
  }
  @keyframes title-in {
    from {
      opacity: 0;
      transform: translateY(8px);
    }
    to {
      opacity: 1;
      transform: none;
    }
  }
  @media (prefers-reduced-motion: reduce) {
    .sheet {
      animation: none;
    }
    .bar-title {
      transition: none;
    }
  }
</style>
