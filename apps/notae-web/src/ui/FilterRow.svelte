<script lang="ts">
  // The filters under the library's title (FilterRow.kt): on All scores and a composer's scores the library section
  // (when the library has sections), the composer (when it has composers) and the sort; then, on every list of
  // scores, the layout. Each chooser is a short radio list; a choice closes it and goes to the core.
  import type { Action, LibraryView, ScoreSort, Snapshot } from '../lib/core/types';
  import { t } from '../lib/i18n';
  import type { StringKey } from '../lib/strings.gen';
  import ComposerChip from './ComposerChip.svelte';
  import Icon from './Icon.svelte';

  let { snapshot, send }: { snapshot: Snapshot; send: (action: Action) => void } = $props();

  type Choice = { name: string; action: Action };
  type Chooser = { title: string; choices: Choice[]; chosen: number };

  const SORTS: [ScoreSort, StringKey][] = [
    ['Number', 'sort_number'],
    ['Title', 'sort_title'],
  ];
  /** Compact is the list; Normal the grid of half pages; Relaxed the grid of whole pages. */
  const LAYOUTS: [LibraryView, StringKey][] = [
    ['List', 'layout_compact'],
    ['Grid', 'layout_normal'],
    ['Relaxed', 'layout_relaxed'],
  ];

  const key = $derived(snapshot.section_key);
  const filters = $derived(key === 'all' || key.startsWith('composer:'));
  const sections = $derived(snapshot.library_layout?.sections ?? []);
  const section = $derived(
    snapshot.library_section === null ? null : (sections[snapshot.library_section] ?? null),
  );
  const sectionName = $derived(section?.name ?? t('all_sections'));
  const sortName = $derived(t(SORTS.find(([sort]) => sort === snapshot.layout.score_sort)![1]));
  const view = $derived(snapshot.layout.library_view);
  const layoutName = $derived(t(LAYOUTS.find(([layout]) => layout === view)![1]));

  let dialog = $state<HTMLDialogElement>();
  // Raw: a choice's action goes to the Worker as it is, and a proxy cannot be posted.
  let chooser = $state.raw<Chooser | null>(null);

  function open(next: Chooser): void {
    chooser = next;
    dialog?.showModal();
  }

  function choose(action: Action): void {
    dialog?.close();
    send(action);
  }

  const chooseSection = () =>
    open({
      title: t('library_sections'),
      choices: [
        { name: t('all_sections'), action: { type: 'SelectLibrarySection', index: null } },
        ...sections.map((s, index) => ({
          name: s.name,
          action: { type: 'SelectLibrarySection', index } as const,
        })),
      ],
      chosen: section === null ? 0 : (snapshot.library_section ?? 0) + 1,
    });

  const chooseSort = () =>
    open({
      title: t('sort_by'),
      choices: SORTS.map(([sort, name]) => ({
        name: t(name),
        action: { type: 'SetScoreSort', sort },
      })),
      chosen: SORTS.findIndex(([sort]) => sort === snapshot.layout.score_sort),
    });

  const chooseLayout = () =>
    open({
      title: t('library_layout'),
      choices: LAYOUTS.map(([layout, name]) => ({
        name: t(name),
        action: { type: 'SetLibraryView', view: layout },
      })),
      chosen: LAYOUTS.findIndex(([layout]) => layout === view),
    });
</script>

<div class="filters">
  {#if filters && sections.length > 0}
    <button
      type="button"
      class="chip"
      aria-pressed={section !== null}
      aria-label={t('choose_section', sectionName)}
      onclick={chooseSection}
    >
      {sectionName}<Icon name="down" />
    </button>
  {/if}
  {#if filters && snapshot.composers.length > 0}
    <ComposerChip {snapshot} {send} />
  {/if}
  {#if filters}
    <button
      type="button"
      class="chip"
      aria-pressed="false"
      aria-label={t('sort_by_choice', sortName)}
      onclick={chooseSort}
    >
      {sortName}<Icon name="down" />
    </button>
  {/if}
  <button
    type="button"
    class="icon layout"
    aria-label={t('library_layout_choice', layoutName)}
    title={t('library_layout_choice', layoutName)}
    onclick={chooseLayout}
  >
    <Icon name={view === 'List' ? 'list' : 'grid'} />
  </button>
</div>

<dialog bind:this={dialog} aria-labelledby="filter-title">
  {#if chooser !== null}
    <h2 id="filter-title">{chooser.title}</h2>
    <div class="choices" role="radiogroup" aria-labelledby="filter-title">
      {#each chooser.choices as choice, i (i)}
        <label>
          <input
            type="radio"
            name="filter"
            checked={i === chooser.chosen}
            onchange={() => choose(choice.action)}
          />
          <span>{choice.name}</span>
        </label>
      {/each}
    </div>
    <div class="actions">
      <button type="button" class="text" onclick={() => dialog?.close()}>{t('dismiss')}</button>
    </div>
  {/if}
</dialog>

<style>
  /* The chips stay on one row that scrolls sideways when the window is narrow; the page itself never does. */
  .filters {
    display: flex;
    align-items: center;
    gap: var(--space-s);
    min-width: 0;
    /* Room for the focus ring, which the scrolling row would clip. */
    margin: -4px;
    padding: 4px;
    overflow-x: auto;
    scrollbar-width: none;
  }
  .filters > * {
    flex: none;
  }
  .layout {
    margin-inline-start: auto;
  }
  .chip :global(svg) {
    width: 16px;
    height: 16px;
  }
  .choices {
    display: grid;
    max-height: 60dvh;
    overflow: auto;
  }
  label {
    display: flex;
    align-items: center;
    gap: var(--space-m);
    min-height: 48px;
    cursor: pointer;
  }
</style>
