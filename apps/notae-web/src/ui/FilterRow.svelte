<script lang="ts">
  // The filters under the library's title (FilterRow.kt): on All scores, a composer's scores, Recent and Favorites
  // the library section and the composer, each offering only what the view has (the core's lists); other lists have
  // none. The layout and the sort are in the ⋮ next to search (LibraryMenu.svelte, #207). Each chooser is a short
  // radio list dropping down from its chip (Dropdown.svelte, #214); on a phone it is a bottom sheet, as the Android
  // phone's. A choice closes it and goes to the core.
  import type { Action, Snapshot } from '../lib/core/types';
  import { t } from '../lib/i18n';
  import ComposerChip from './ComposerChip.svelte';
  import Dropdown from './Dropdown.svelte';
  import Icon from './Icon.svelte';

  let { snapshot, send }: { snapshot: Snapshot; send: (action: Action) => void } = $props();

  type Choice = { name: string; action: Action };
  type Chooser = { title: string; choices: Choice[]; chosen: number };

  const key = $derived(snapshot.section_key);
  const filters = $derived(
    key === 'all' || key === 'recent' || key === 'favorites' || key.startsWith('composer:'),
  );
  const sections = $derived(snapshot.library_layout?.sections ?? []);
  /** The sections the view has, with their indexes in the layout. */
  const offered = $derived(
    snapshot.filter_sections.flatMap((index) =>
      sections[index] === undefined ? [] : [{ index, name: sections[index].name }],
    ),
  );
  const section = $derived(
    snapshot.library_section === null ? null : (sections[snapshot.library_section] ?? null),
  );
  const sectionName = $derived(section?.name ?? t('all_sections'));

  const sectionChooser = $derived<Chooser>({
    title: t('library_sections'),
    choices: [
      { name: t('all_sections'), action: { type: 'SelectLibrarySection', index: null } },
      ...offered.map(({ index, name }) => ({
        name,
        action: { type: 'SelectLibrarySection', index } as const,
      })),
    ],
    chosen: offered.findIndex(({ index }) => index === snapshot.library_section) + 1,
  });
</script>

{#if filters}
  <div class="filters">
    {#if offered.length > 0}
      <Dropdown
        label={sectionChooser.title}
        entries={sectionChooser.choices.map((choice, i) => ({
          name: choice.name,
          checked: i === sectionChooser.chosen,
          run: () => send(choice.action),
        }))}
        buttonClass="chip"
        buttonLabel={t('choose_section', sectionName)}
        pressed={section !== null}
        sheet
      >
        {sectionName}<Icon name="down" />
      </Dropdown>
    {/if}
    {#if snapshot.filter_composers.length > 0}
      <ComposerChip {snapshot} {send} />
    {/if}
  </div>
{/if}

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
  .filters > :global(*) {
    flex: none;
  }
  .filters :global(.chip svg) {
    width: 16px;
    height: 16px;
  }
</style>
