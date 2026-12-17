<script lang="ts">
  // The wide window's sidebar (W1, #157): the fold button, the sections with their counts, the sets under them and
  // Settings at the foot. It folds into a rail of icons: the sidebar is one layer of a fixed size that slides on its
  // own (W4: transform only, Medium, emphasized), the names fading out in the first 60 ms and in over the last 60 ms;
  // the grid beside it takes its new width at once.
  import type { Action, Snapshot } from '../lib/core/types';
  import { titleText } from '../lib/format';
  import { t } from '../lib/i18n';
  import Icon from './Icon.svelte';

  let {
    snapshot,
    send,
    rail,
    onToggle,
    inert = false,
  }: {
    snapshot: Snapshot;
    send: (action: Action) => void;
    /** Folded: icons alone, each named for a screen reader. */
    rail: boolean;
    /** The fold button was pressed. */
    onToggle: () => void;
    /** Out of reach under the details sheet's scrim: no pointer and no keyboard (#211). */
    inert?: boolean;
  } = $props();

  /** PhoneChrome.kt `navSelected`: All scores stays picked for a composer's scores, Sets for the sets section. */
  function picked(key: string, current: string): boolean {
    return key === current || (key === 'all' && current.startsWith('composer:'));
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
</script>

<nav class="sidebar" class:rail aria-label={t('web_sections')} {inert} data-screen-still>
  <div class="panel"></div>
  <div class="head">
    <button
      type="button"
      class="item toggle"
      aria-expanded={!rail}
      aria-label={rail ? t('library_show_sidebar') : t('library_hide_sidebar')}
      onclick={onToggle}
    >
      <Icon name={rail ? 'panel-left-open' : 'panel-left-close'} />
    </button>
    <span class="brand label" aria-hidden="true">Notæ</span>
  </div>
  {#each snapshot.sections as section (section.key)}
    <button
      type="button"
      class="item section"
      aria-current={picked(section.key, snapshot.section_key) ? 'page' : undefined}
      aria-label={rail ? titleText(section.title) : undefined}
      title={rail ? titleText(section.title) : undefined}
      onclick={() => send({ type: 'SelectSection', key: section.key })}
    >
      <Icon name={icon(section.key)} />
      <span class="label">{titleText(section.title)}</span>
      <span class="count label">{section.count}</span>
    </button>
  {/each}
  {#if snapshot.set_cards.length > 0}
    <div class="sets label" inert={rail}>
      <h2>{titleText({ type: 'Sets' })}</h2>
      {#each snapshot.set_cards as card (card.id)}
        <button
          type="button"
          class="item set"
          aria-current={snapshot.section_key === `set:${card.id}` ? 'page' : undefined}
          onclick={() => send({ type: 'OpenSet', set_id: card.id })}
        >
          {card.name}
        </button>
      {/each}
    </div>
  {/if}
  <button
    type="button"
    class="item settings"
    aria-label={t('screen_settings')}
    title={rail ? t('screen_settings') : undefined}
    onclick={() => send({ type: 'OpenSettings' })}
  >
    <Icon name="settings" />
    <span class="label" aria-hidden="true">{t('screen_settings')}</span>
  </button>
</nav>

<style>
  /* One size folded or not: only the panel behind it and the names move. */
  .sidebar {
    --open: var(--sidebar);
    --folded: var(--rail);
    position: sticky;
    top: 0;
    z-index: 1;
    box-sizing: border-box;
    display: flex;
    flex-direction: column;
    gap: 2px;
    width: var(--open);
    height: 100dvh;
    padding: var(--space-m) 10px;
    overflow: hidden auto;
    /* The folded sidebar's empty part lets the clicks through to the list under it. */
    pointer-events: none;
  }
  .sidebar > :not(.panel) {
    pointer-events: auto;
  }
  .panel {
    position: absolute;
    inset: 0;
    z-index: -1;
    border-inline-end: 1px solid var(--line);
    background: var(--bg);
    transition: transform var(--motion-medium) var(--ease-emphasized);
  }
  .rail .panel {
    transform: translateX(calc(var(--folded) - var(--open)));
  }
  .head {
    display: flex;
    align-items: center;
    gap: var(--space-s);
    margin-bottom: var(--space-s);
  }
  .brand {
    font-weight: 700;
  }
  .item {
    box-sizing: border-box;
    display: flex;
    flex: none;
    align-items: center;
    gap: 12px;
    width: 100%;
    min-height: 40px;
    /* The icon sits in the middle of the rail, open or folded, so it never moves. */
    padding: 0 var(--space-m);
    border: none;
    border-radius: 8px;
    background: none;
    color: var(--text);
    font: inherit;
    font-size: var(--text-s);
    text-align: start;
    cursor: pointer;
    /* Folded, the faded names stay in the row past its end, clipped: the icon keeps its size. */
    overflow: hidden;
  }
  .item > :global(svg) {
    flex: none;
  }
  .head .item {
    width: auto;
  }
  .item:hover {
    background: var(--field);
  }
  .item[aria-current='page'] {
    background: var(--accent-soft);
    font-weight: 600;
  }
  .rail .item {
    width: calc(var(--folded) - 20px);
  }
  .section .label:first-of-type {
    flex: 1;
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .count {
    flex: none;
    color: var(--text-muted);
    font-size: 0.75rem;
  }
  .sets {
    display: grid;
    gap: 2px;
  }
  .sets h2 {
    margin: 0;
    padding: var(--space-m) 10px var(--space-xs);
    color: var(--text-muted);
    font-size: 0.6875rem;
    font-weight: 600;
    letter-spacing: 0.05em;
    text-transform: uppercase;
  }
  /* A block, not a flex row: a long name ends in an ellipsis. */
  .set {
    display: block;
    min-height: 32px;
    line-height: 32px;
    /* Under the sections' names: their padding, a 24 px icon and the 12 px gap after it. */
    padding-inline-start: calc(var(--space-m) + 24px + 12px);
    overflow: hidden;
    color: var(--text-muted);
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .settings {
    margin-top: auto;
  }
  /* The names fade in over the last 60 ms of the unfolding, and out in the first 60 ms of the folding. */
  .label {
    transition: opacity 60ms linear calc(var(--motion-medium) - 60ms);
  }
  .rail .label {
    opacity: 0;
    pointer-events: none;
    transition-delay: 0ms;
  }
  @media (prefers-reduced-motion: reduce) {
    .panel,
    .label {
      transition: none;
    }
  }
</style>
