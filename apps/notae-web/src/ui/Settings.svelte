<script lang="ts">
  // Settings as list and detail (W3, SettingsScreen.kt): the entries in their groups with their value lines on the
  // left (Library and Sync; Opening scores, Library view and Language; Backup; About Notae), the chosen page on the
  // right, the first chosen when Settings opens. A narrow window shows the list, then the chosen page alone with its
  // own Back to the list.
  import { flushSync } from 'svelte';
  import type { Action, Snapshot, SyncError } from '../lib/core/types';
  import { syncStatusText } from '../lib/format';
  import { t } from '../lib/i18n';
  import type { StringKey } from '../lib/strings.gen';
  import { keepData, needsInstall, storageState, type StorageState } from '../lib/storage';
  import Banner from './Banner.svelte';
  import Icon from './Icon.svelte';
  import SettingsPages, {
    LANGUAGES,
    opening,
    OPENINGS,
    VIEWS,
    type LibraryHost,
    type SettingsPage,
  } from './SettingsPages.svelte';
  import type { SyncHost } from './SyncCard.svelte';

  let {
    snapshot,
    send,
    library,
    syncHost,
    syncRefused,
    storage = storageState,
    keep = keepData,
    install = needsInstall(),
  }: {
    snapshot: Snapshot;
    send: (action: Action) => void;
    library: LibraryHost;
    syncHost: SyncHost;
    /** Why the last Create or Join of sync did not begin. */
    syncRefused: SyncError | null;
    /** For tests: the browser's storage estimate, the request to keep it, and the install hint. */
    storage?: () => Promise<StorageState | null>;
    keep?: () => Promise<boolean>;
    install?: boolean;
  } = $props();

  const GROUPS: [SettingsPage, StringKey][][] = [
    [
      ['library', 'settings_library'],
      ['sync', 'settings_sync'],
    ],
    [
      ['opening', 'settings_opening_scores'],
      ['view', 'settings_library_view'],
      ['language', 'settings_language'],
    ],
    [['backup', 'settings_backup']],
    [['about', 'settings_about']],
  ];
  const ENTRIES = GROUPS.flat();

  // List and page side by side from 960 px, as the library's details pane.
  const wideQuery = matchMedia('(min-width: 960px)');
  let wide = $state(wideQuery.matches);
  $effect(() => {
    const changed = () => (wide = wideQuery.matches);
    wideQuery.addEventListener('change', changed);
    return () => wideQuery.removeEventListener('change', changed);
  });

  /** The page chosen in the list; a wide window shows the first until another is chosen. */
  let chosen = $state<SettingsPage | null>(null);
  const page = $derived(wide ? (chosen ?? 'library') : chosen);
  const title = $derived(page === null ? '' : t(ENTRIES.find(([entry]) => entry === page)![1]));
  let kept = $state<StorageState | null>(null);
  let region = $state<HTMLElement>();

  function value(entry: SettingsPage): string {
    switch (entry) {
      case 'library': {
        const link = library.link;
        if (link !== null) {
          return t(
            'settings_pair',
            t('settings_source_link'),
            link.url.replace(/^[a-z]+:\/\//i, ''),
          );
        }
        // A ZIP and a folder are both copied in once, and which it was is not kept: say where it is.
        const name = snapshot.settings.library_name ?? '';
        return name === ''
          ? t('web_storage_stored')
          : t('settings_pair', t('web_storage_stored'), name);
      }
      case 'sync':
        return snapshot.sync.phase === 'Off'
          ? t('sync_off')
          : t('settings_pair', t('sync_on'), syncStatusText(snapshot.sync));
      case 'opening':
        return t(OPENINGS[opening(snapshot.layout)]!);
      case 'view': {
        const view = VIEWS.find(([v]) => v === snapshot.layout.library_view);
        return view === undefined ? '' : t(view[1]);
      }
      case 'language': {
        const language = LANGUAGES.find(([tag]) => tag === snapshot.language) ?? LANGUAGES[0]!;
        return t(language[1]);
      }
      case 'backup':
        return t('settings_sets');
      case 'about':
        return t(
          'settings_pair',
          t('settings_version_value', __NOTAE_VERSION__),
          t('settings_tour'),
        );
    }
  }

  let list = $state<HTMLElement>();
  let pageBack = $state<HTMLButtonElement>();

  /** Opens [entry]'s page; on a narrow window, where the list goes, the keyboard goes into the page. */
  function choose(entry: SettingsPage): void {
    chosen = entry;
    if (wide) return;
    flushSync();
    pageBack?.focus();
  }

  /** Closes a narrow window's page, and the keyboard goes back to its entry in the list. */
  function closePage(): void {
    const was = chosen;
    chosen = null;
    flushSync();
    list?.querySelector<HTMLElement>(`[data-entry="${was}"]`)?.focus();
  }

  /**
   * The app's Back (the browser's Back and Escape): a narrow window's page goes back to the list, and true says
   * it did. Otherwise false, and the app closes Settings.
   */
  export function back(): boolean {
    if (wide || chosen === null) return false;
    closePage();
    return true;
  }

  /** Escape on a narrow window's page goes back to the list, not out of Settings. */
  function keyDown(event: KeyboardEvent): void {
    if (event.key !== 'Escape' || document.querySelector('dialog[open]') !== null) return;
    if (back()) event.preventDefault();
  }

  async function refresh(): Promise<void> {
    kept = await storage();
  }

  async function keepNow(): Promise<void> {
    await keep();
    await refresh();
  }

  $effect(() => {
    void refresh();
  });

  // The keyboard goes to the screen when it opens.
  $effect(() => region?.focus());
</script>

<!-- svelte-ignore a11y_no_noninteractive_element_interactions -->
<main class="settings" class:wide tabindex="-1" bind:this={region} onkeydown={keyDown}>
  <div class="banner"><Banner banner={snapshot.banner} {send} /></div>
  {#if page === null || wide}
    <nav class="list" aria-labelledby="settings-title" bind:this={list}>
      <header class="bar">
        <button
          type="button"
          class="icon"
          aria-label={t('details_back')}
          onclick={() => send({ type: 'CloseSettings' })}
        >
          <Icon name="back" />
        </button>
        <h1 id="settings-title">{t('screen_settings')}</h1>
      </header>
      {#each GROUPS as group, index (index)}
        <div class="group">
          {#each group as [entry, label] (entry)}
            <button
              type="button"
              class="entry"
              data-entry={entry}
              aria-current={page === entry ? 'page' : undefined}
              onclick={() => choose(entry)}
            >
              <span class="name">{t(label)}</span>
              <span class="value">{value(entry)}</span>
            </button>
          {/each}
        </div>
      {/each}
    </nav>
  {/if}
  {#if page !== null}
    <section class="page" aria-labelledby="settings-page-title">
      <header class="bar">
        {#if !wide}
          <button
            type="button"
            class="icon"
            aria-label={t('web_settings_back')}
            bind:this={pageBack}
            onclick={closePage}
          >
            <Icon name="back" />
          </button>
        {/if}
        <!-- Shown as Notæ, read as the word Notae (#204). -->
        <h2
          id="settings-page-title"
          aria-label={title.includes('æ') ? title.replace('æ', 'ae') : undefined}
        >
          {title}
        </h2>
      </header>
      <SettingsPages
        {page}
        {snapshot}
        {send}
        {library}
        {syncHost}
        {syncRefused}
        {kept}
        {install}
        onKeep={keepNow}
      />
    </section>
  {/if}
</main>

<style>
  .settings {
    box-sizing: border-box;
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    align-content: start;
    gap: var(--space-m);
    max-width: 45rem;
    min-height: 100dvh;
    margin: 0 auto;
    padding: var(--space-s) var(--space-m) var(--space-l);
    outline: none;
  }
  .settings.wide {
    grid-template-columns: 280px minmax(0, 1fr);
    max-width: none;
    margin: 0;
    padding: 0;
    gap: 0;
  }
  .banner:empty {
    display: none;
  }
  .wide .banner {
    grid-column: 1 / -1;
  }
  h1 {
    margin: 0;
    font-size: var(--text-l);
  }
  h2 {
    margin: 0;
    font-size: var(--text-l);
    font-weight: 650;
  }
  .list {
    display: grid;
    align-content: start;
    gap: var(--space-s);
  }
  .group {
    display: grid;
    gap: 2px;
  }
  .wide .list {
    position: sticky;
    top: 0;
    height: 100dvh;
    overflow: auto;
    box-sizing: border-box;
    padding: var(--space-s) var(--space-s) var(--space-l);
    border-right: 1px solid var(--line);
  }
  .list .bar {
    margin-bottom: var(--space-s);
  }
  .entry {
    display: grid;
    gap: 2px;
    min-height: 56px;
    padding: 9px 12px;
    border: none;
    border-radius: 24px;
    background: none;
    color: var(--text);
    font: inherit;
    text-align: start;
    cursor: pointer;
  }
  /* The narrow list is a card of rows per group, as on a phone. */
  .settings:not(.wide) .group {
    gap: 0;
    overflow: hidden;
    border-radius: var(--radius);
    background: var(--surface);
  }
  .settings:not(.wide) .entry {
    border-radius: 0;
  }
  .settings:not(.wide) .entry + .entry {
    border-top: 1px solid var(--line);
  }
  .entry[aria-current='page'] {
    background: var(--accent-soft);
    font-weight: 600;
  }
  .value {
    overflow: hidden;
    color: var(--text-muted);
    font-size: var(--text-s);
    font-weight: 400;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .page {
    display: grid;
    align-content: start;
    gap: var(--space-s);
    min-width: 0;
  }
  .wide .page {
    box-sizing: border-box;
    width: 100%;
    max-width: calc(680px + 2 * 40px);
    padding: var(--space-m) 40px var(--space-l);
  }
</style>
