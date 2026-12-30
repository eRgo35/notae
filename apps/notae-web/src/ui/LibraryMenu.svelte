<script lang="ts">
  // The ⋮ (More options) next to search (#186, #187, #207), as Samsung Notes' menu has it: plain one-line labels,
  // 52 px rows of 15 px text, about 220 px wide, its end edge 10 px from the window's and its top under the bar. On a
  // list of scores Select (picking with none picked yet), View and Sort (but on Recent, which keeps the order of
  // opening); among the sets View, Sort and Export sets; Settings too where the window has no side panel with it. An
  // open set has View, then after a divider Edit set and Delete set (#228).
  // View and Sort open a second menu in its place, headed by their name, the current choice in the accent with a
  // tick; a choice closes it. The menu opens from the keyboard as from a tap: arrows move through it, Escape gives
  // the keyboard back.
  import { flushSync } from 'svelte';
  import type { Action, LibraryView, ScoreSort, SetsSort, Snapshot } from '../lib/core/types';
  import { t } from '../lib/i18n';
  import { duration, motion } from '../lib/motion';
  import type { StringKey } from '../lib/strings.gen';
  import Icon from './Icon.svelte';

  let {
    snapshot,
    send,
    settings,
    onSelect,
    onExport,
    setId,
  }: {
    snapshot: Snapshot;
    send: (action: Action) => void;
    /** Settings is in the menu: the window has no side panel with it. */
    settings: boolean;
    /** Starts picking with none picked; undefined where nothing can be picked (the sets). */
    onSelect?: () => void;
    /** Exports the sets; undefined away from them. */
    onExport?: () => void;
    /** The open set, whose Edit set and Delete set end the menu; undefined away from a set. */
    setId?: string;
  } = $props();

  /** Compact is the list; Normal the grid of half pages; Relaxed the grid of whole pages. */
  const LAYOUTS: [LibraryView, StringKey][] = [
    ['List', 'layout_compact'],
    ['Grid', 'layout_normal'],
    ['Relaxed', 'layout_relaxed'],
  ];
  const SCORE_SORTS: [ScoreSort, StringKey][] = [
    ['Number', 'sort_number'],
    ['Title', 'sort_title'],
  ];
  const SETS_SORTS: [SetsSort, StringKey][] = [
    ['Edited', 'sets_sort_edited'],
    ['Name', 'sets_sort_name'],
    ['Date', 'sets_sort_date'],
    ['Custom', 'sets_sort_custom'],
  ];

  /** [apart]: a divider stands before it. */
  type Item = { name: string; disabled?: boolean; apart?: boolean; run: () => void };
  type Choice = { name: string; chosen: boolean; action: Action };
  type Page = { heading: string; choices: Choice[] };

  const key = $derived(snapshot.section_key);
  /** The second menu Sort opens here, or null where nothing sorts (Recent, a set). */
  const sorts = $derived.by((): Page | null => {
    if (key === 'sets')
      return {
        heading: t('library_sort'),
        choices: SETS_SORTS.map(([sort, name]) => ({
          name: t(name),
          chosen: sort === snapshot.layout.sets_sort,
          action: { type: 'SetSetsSort', sort },
        })),
      };
    if (key === 'all' || key === 'favorites' || key.startsWith('composer:'))
      return {
        heading: t('library_sort'),
        choices: SCORE_SORTS.map(([sort, name]) => ({
          name: t(name),
          chosen: sort === snapshot.layout.score_sort,
          action: { type: 'SetScoreSort', sort },
        })),
      };
    return null;
  });
  const views = $derived<Page>({
    heading: t('library_view'),
    // An open set is always the grid, so there Compact is not offered, and chosen elsewhere it reads as Normal.
    choices: LAYOUTS.filter(([view]) => setId === undefined || view !== 'List').map(
      ([view, name]) => ({
        name: t(name),
        chosen:
          view === snapshot.layout.library_view ||
          (setId !== undefined && view === 'Grid' && snapshot.layout.library_view === 'List'),
        action: { type: 'SetLibraryView', view },
      }),
    ),
  });

  const items = $derived.by(() => {
    const list: Item[] = [];
    if (onSelect !== undefined) {
      const select = onSelect;
      list.push({ name: t('selection_select'), disabled: snapshot.rows.length === 0, run: select });
    }
    list.push({ name: t('library_view'), run: () => turnTo(views) });
    const sortPage = sorts;
    if (sortPage !== null) list.push({ name: t('library_sort'), run: () => turnTo(sortPage) });
    if (onExport !== undefined) list.push({ name: t('settings_export'), run: onExport });
    if (settings)
      list.push({ name: t('screen_settings'), run: () => send({ type: 'OpenSettings' }) });
    if (setId !== undefined) {
      const set_id = setId;
      list.push({ name: t('set_edit'), apart: true, run: () => send({ type: 'EditSet', set_id }) });
      const disabled = snapshot.set_entries.length < 2;
      const sort = (by: 'Number' | 'Title') => () => send({ type: 'SortSet', set_id, by });
      list.push({ name: t('set_sort_number'), disabled, run: sort('Number') });
      list.push({ name: t('set_sort_title'), disabled, run: sort('Title') });
      const archived = snapshot.set_cards.some((card) => card.id === set_id && card.archived);
      list.push({
        name: t(archived ? 'set_unarchive' : 'set_archive'),
        run: () => send({ type: 'ArchiveSet', set_id, archived: !archived }),
      });
      list.push({ name: t('set_delete'), run: () => send({ type: 'DeleteSet', set_id }) });
    }
    return list;
  });

  const id = $props.id();
  let open = $state(false);
  /** The second menu shown in the menu's place, or null for the menu's own items. */
  let page = $state.raw<Page | null>(null);
  /** How far the menu's end edge reaches past the ⋮'s, to stand 10 px from the window's. */
  let reach = $state(0);
  let button = $state<HTMLButtonElement>();
  let menu = $state<HTMLElement>();

  const enabled = (): HTMLElement[] => [
    ...(menu?.querySelectorAll<HTMLElement>(
      '[role="menuitem"]:not(:disabled), [role="menuitemradio"]',
    ) ?? []),
  ];

  /** Shows [next] in the menu's place, the keyboard on its current choice. It comes in from the end, the items leave to
      the start and the menu grows to its height (W4, Medium). */
  function turnTo(next: Page): void {
    const before = menu?.offsetHeight;
    page = next;
    open = true;
    flushSync();
    const ms = duration(motion.medium);
    if (menu !== undefined && before !== undefined && ms > 0) {
      const timing = { duration: ms, easing: 'cubic-bezier(0.22, 0.25, 0, 1)' };
      menu.animate(
        [
          { height: `${before}px`, overflow: 'hidden' },
          { height: `${menu.offsetHeight}px`, overflow: 'hidden' },
        ],
        timing,
      );
      const way = getComputedStyle(menu).direction === 'rtl' ? -1 : 1;
      menu
        .querySelector('.page')
        ?.animate([{ transform: `translateX(${way * 33}%)`, opacity: 0 }, {}], timing);
    }
    (menu?.querySelector<HTMLElement>('[aria-checked="true"]') ?? enabled()[0])?.focus();
  }

  /** Opens the menu with the keyboard on its first item, or its last. */
  function show(at: 'first' | 'last' = 'first'): void {
    page = null;
    const box = button?.getBoundingClientRect();
    if (box !== undefined) {
      const rtl = getComputedStyle(button!).direction === 'rtl';
      reach = Math.max(0, (rtl ? box.left : window.innerWidth - box.right) - EDGE);
    }
    open = true;
    flushSync();
    const all = enabled();
    (at === 'first' ? all[0] : all.at(-1))?.focus();
  }

  /** The menu's end edge from the window's, as Samsung Notes'. */
  const EDGE = 10;

  /** Closes the menu; the keyboard goes back to the ⋮. */
  function close(): void {
    open = false;
    page = null;
    button?.focus();
  }

  /** An item's action, once the menu is closed: what it opens gives the keyboard back to the ⋮. */
  function run(item: Item): void {
    close();
    item.run();
  }

  /** A second menu's choice: the menu closes and the choice goes to the core. */
  function choose(choice: Choice): void {
    close();
    send(choice.action);
  }

  function buttonKey(event: KeyboardEvent): void {
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      show(event.key === 'ArrowDown' ? 'first' : 'last');
    }
  }

  function menuKey(event: KeyboardEvent): void {
    const all = enabled();
    const at = all.indexOf(document.activeElement as HTMLElement);
    const to = (index: number) => {
      event.preventDefault();
      all[(index + all.length) % all.length]?.focus();
    };
    if (event.key === 'ArrowDown') to(at + 1);
    else if (event.key === 'ArrowUp') to(at - 1);
    else if (event.key === 'Home') to(0);
    else if (event.key === 'End') to(all.length - 1);
    else if (event.key === 'Tab') {
      open = false;
      page = null;
    }
  }

  // A press anywhere else closes it, and so does the keyboard leaving it.
  $effect(() => {
    if (!open) return;
    const away = (event: Event) => {
      const at = event.target as Node | null;
      if (at !== null && (menu?.contains(at) === true || button?.contains(at) === true)) return;
      open = false;
      page = null;
    };
    // Escape closes it wherever the keyboard is, as a screen still sliding in can keep the focus off its items. Taken
    // here: the app's Back leaves an Escape that was handled.
    const escape = (event: KeyboardEvent) => {
      if (event.key !== 'Escape') return;
      event.preventDefault();
      event.stopPropagation();
      close();
    };
    document.addEventListener('pointerdown', away, true);
    document.addEventListener('focusin', away, true);
    document.addEventListener('keydown', escape, true);
    return () => {
      document.removeEventListener('pointerdown', away, true);
      document.removeEventListener('focusin', away, true);
      document.removeEventListener('keydown', escape, true);
    };
  });
</script>

<div class="more">
  <button
    bind:this={button}
    type="button"
    class="icon"
    aria-label={t('more_options')}
    aria-haspopup="menu"
    aria-expanded={open}
    aria-controls={open ? `${id}-menu` : undefined}
    onclick={() => (open ? close() : show())}
    onkeydown={buttonKey}
  >
    <Icon name="more" />
  </button>
  {#if open}
    <div
      bind:this={menu}
      id="{id}-menu"
      class="menu"
      role="menu"
      tabindex="-1"
      aria-label={page?.heading ?? t('more_options')}
      style:inset-inline-end="{-reach}px"
      onkeydown={menuKey}
    >
      {#if page === null}
        {#each items as item (item.name)}
          {#if item.apart}<hr />{/if}
          <button
            type="button"
            role="menuitem"
            tabindex="-1"
            disabled={item.disabled}
            onclick={() => run(item)}
          >
            <span>{item.name}</span>
          </button>
        {/each}
      {:else}
        <div class="page" role="presentation">
          <span class="heading" aria-hidden="true">{page.heading}</span>
          {#each page.choices as choice (choice.name)}
            <button
              type="button"
              role="menuitemradio"
              tabindex="-1"
              aria-checked={choice.chosen}
              class:chosen={choice.chosen}
              onclick={() => choose(choice)}
            >
              <span>{choice.name}</span>
              {#if choice.chosen}<span class="check"><Icon name="check" /></span>{/if}
            </button>
          {/each}
        </div>
      {/if}
    </div>
  {/if}
</div>

<style>
  .more {
    position: relative;
    flex: none;
  }
  /* Samsung Notes' popup (#207): a 220 px surface rounded 24 px, its top under the bar and its end edge 10 px from
     the window's ([reach]), a soft shadow, one 15 px line per 52 px row. */
  .menu {
    position: absolute;
    inset-block-start: calc(100% + var(--space-xs));
    z-index: 2;
    display: grid;
    width: 220px;
    max-width: calc(100vw - 20px);
    padding: 8px 0;
    border-radius: 24px;
    background: var(--surface);
    box-shadow: 0 10px 30px rgb(0 0 0 / 0.16);
    transform-origin: top right;
    /* It grows from its button, fading in (W1, #214). */
    animation: menu-in var(--motion-quick) var(--ease-emphasized);
  }
  @keyframes menu-in {
    from {
      opacity: 0;
      transform: scale(0.95);
    }
  }
  /* Less motion: it fades in where it stands. */
  @media (prefers-reduced-motion: reduce) {
    @keyframes menu-in {
      from {
        opacity: 0;
      }
    }
  }
  .menu:focus {
    outline: none;
  }
  [role='menuitem'],
  [role='menuitemradio'] {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: var(--space-m);
    min-height: 52px;
    padding: 0 22px;
    border: none;
    background: none;
    color: var(--text);
    font: inherit;
    font-size: 15px;
    text-align: start;
    white-space: nowrap;
    cursor: pointer;
  }
  hr {
    width: 100%;
    margin: 4px 0;
    border: none;
    border-top: 1px solid var(--line);
  }
  /* A second menu's name over its choices, small and muted. */
  .heading {
    padding: 10px 22px 4px;
    color: var(--text-muted);
    font-size: 12px;
    font-weight: 600;
  }
  [role='menuitemradio'].chosen {
    color: var(--accent);
    font-weight: 600;
  }
  .check {
    display: flex;
    color: var(--accent);
  }
  [role='menuitem']:hover:not(:disabled),
  [role='menuitemradio']:hover {
    background: color-mix(in srgb, currentColor 6%, transparent);
  }
  [role='menuitem']:focus-visible,
  [role='menuitemradio']:focus-visible {
    outline-offset: -2px;
    border-radius: 12px;
  }
  [role='menuitem']:disabled {
    color: var(--text-muted);
    opacity: 0.6;
    cursor: default;
  }
  @media (forced-colors: active) {
    .menu {
      border: 1px solid;
    }
  }
</style>
