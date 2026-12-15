<script lang="ts">
  // The library's sections, as the Android app's side panel (a wide window) and bottom bar (a
  // narrow one): All scores, Recent, Favorites and Sets, each with its count beside it in the side
  // panel. All scores stays picked for a composer's scores, Sets inside a set.
  import type { Action, SectionEntry, Snapshot } from '../lib/core/types';
  import { titleText } from '../lib/format';
  import { t } from '../lib/i18n';
  import Icon from './Icon.svelte';

  let {
    snapshot,
    send,
    rail = false,
  }: {
    snapshot: Snapshot;
    send: (action: Action) => void;
    /** The collapsed side panel: icons alone, each named for a screen reader. */
    rail?: boolean;
  } = $props();

  /** PhoneChrome.kt `navSelected`. */
  function picked(key: string, current: string): boolean {
    return (
      key === current ||
      (key === 'all' && current.startsWith('composer:')) ||
      (key === 'sets' && current.startsWith('set:'))
    );
  }

  function icon(key: string): 'library' | 'recent' | 'star' | 'sets' {
    switch (key) {
      case 'all':
        return 'library';
      case 'recent':
        return 'recent';
      case 'favorites':
        return 'star';
      default:
        return 'sets';
    }
  }

  /** The bottom bar's shorter name for All scores; it is also the button's name there, as the long name is hidden. */
  const shortName = (section: SectionEntry) =>
    section.key === 'all' ? t('nav_all') : titleText(section.title);
</script>

<nav class="sections" class:rail aria-label={t('web_sections')}>
  <div class="list">
    {#each snapshot.sections as section (section.key)}
      <button
        type="button"
        aria-current={picked(section.key, snapshot.section_key) ? 'page' : undefined}
        aria-label={rail ? titleText(section.title) : undefined}
        title={rail ? titleText(section.title) : undefined}
        onclick={() => send({ type: 'SelectSection', key: section.key })}
      >
        <Icon name={icon(section.key)} />
        <span class="long">{titleText(section.title)}</span>
        <span class="short">{shortName(section)}</span>
        <span class="count">{section.count}</span>
      </button>
    {/each}
  </div>
</nav>

<style>
  .list {
    display: grid;
    gap: var(--space-xs);
    margin: 0;
    padding: 0;
    list-style: none;
  }
  button {
    box-sizing: border-box;
    display: flex;
    align-items: center;
    gap: var(--space-m);
    width: 100%;
    min-height: 48px;
    padding: 0 var(--space-m);
    border: none;
    border-radius: var(--radius);
    background: none;
    color: var(--text);
    font: inherit;
    text-align: start;
    cursor: pointer;
  }
  button[aria-current='page'] {
    background: var(--accent-soft);
    font-weight: 600;
  }
  .long {
    flex: 1;
    min-width: 0;
    overflow-wrap: anywhere;
  }
  .short {
    display: none;
  }
  .count {
    color: var(--text-muted);
    font-size: var(--text-s);
  }
  .rail button {
    justify-content: center;
    padding: 0;
  }
  .rail .long,
  .rail .count {
    display: none;
  }
  /* A narrow window: a bar along the bottom, each section an icon over its short name. */
  @media (max-width: 959.98px) {
    .sections {
      position: fixed;
      inset: auto 0 0;
      z-index: 1;
      padding: var(--space-xs) var(--space-s) max(var(--space-xs), env(safe-area-inset-bottom));
      border-top: 1px solid var(--line);
      background: var(--surface);
    }
    .list {
      grid-template-columns: repeat(auto-fit, minmax(0, 1fr));
    }
    button {
      flex-direction: column;
      justify-content: center;
      gap: 2px;
      min-height: 56px;
      padding: var(--space-xs);
      font-size: var(--text-s);
      text-align: center;
    }
    .long,
    .count {
      display: none;
    }
    .short {
      display: block;
    }
  }
</style>
