<script lang="ts">
  // Settings (SettingsScreen.kt): Back and the title, the banner, then cards: the library (its
  // name; Change opens the Library sheet, which holds the ZIP and the link), Open scores in with the
  // Native notation switch, Sync, Language, Sets and
  // favorites (Export sets, Import sets and how each went), storage on this device (use, whether the
  // browser keeps it, Keep data, and on an iPhone or iPad the install hint), library maintenance
  // (counts, the last scan, Scan library) and About (privacy policy, licenses).
  import type { Action, OpenScoresIn, Snapshot, SyncError } from '../lib/core/types';
  import { importErrorText } from '../lib/format';
  import { t, type Language } from '../lib/i18n';
  import type { StringKey } from '../lib/strings.gen';
  import {
    formatBytes,
    keepData,
    needsInstall,
    storageState,
    type StorageState,
  } from '../lib/storage';
  import Banner from './Banner.svelte';
  import Icon from './Icon.svelte';
  import SyncCard, { type SyncHost } from './SyncCard.svelte';

  let {
    snapshot,
    send,
    onLibrary,
    syncHost,
    syncRefused,
    storage = storageState,
    keep = keepData,
    install = needsInstall(),
  }: {
    snapshot: Snapshot;
    send: (action: Action) => void;
    onLibrary: () => void;
    syncHost: SyncHost;
    /** Why the last Create or Join of sync did not begin. */
    syncRefused: SyncError | null;
    /** For tests: the browser's storage estimate, the request to keep it, and the install hint. */
    storage?: () => Promise<StorageState | null>;
    keep?: () => Promise<boolean>;
    install?: boolean;
  } = $props();

  const settings = $derived(snapshot.settings);
  const scan = $derived(settings.latest_scan);
  let kept = $state<StorageState | null>(null);
  let region = $state<HTMLElement>();

  const CHOICES: [OpenScoresIn, StringKey][] = [
    ['Notae', 'settings_open_in_notae'],
    ['SystemApp', 'settings_open_in_system'],
  ];

  const LANGUAGES: ['' | Language, StringKey][] = [
    ['', 'settings_language_system'],
    ['en', 'settings_language_english'],
    ['pl', 'settings_language_polish'],
  ];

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

<main class="settings" tabindex="-1" bind:this={region}>
  <header class="bar">
    <button
      type="button"
      class="icon"
      aria-label={t('details_back')}
      onclick={() => send({ type: 'CloseSettings' })}
    >
      <Icon name="back" />
    </button>
    <h1>{t('screen_settings')}</h1>
  </header>
  <Banner banner={snapshot.banner} {send} />

  <section aria-labelledby="settings-library">
    <h2 id="settings-library">{t('web_library')}</h2>
    <div class="line">
      <span class="grow">{settings.library_name ?? ''}</span>
      <button type="button" class="tonal" onclick={onLibrary}>{t('settings_change')}</button>
    </div>
  </section>

  <section aria-labelledby="settings-open">
    <h2 id="settings-open">{t('settings_open_scores_in')}</h2>
    <div role="radiogroup" aria-labelledby="settings-open">
      {#each CHOICES as [choice, label] (choice)}
        <label class="line choice">
          <input
            type="radio"
            name="open-scores-in"
            checked={snapshot.layout.open_scores_in === choice}
            onchange={() => send({ type: 'SetOpenScoresIn', choice })}
          />
          <span class="grow">{t(label)}</span>
        </label>
      {/each}
    </div>
    <label class="line choice">
      <span class="grow">{t('settings_native_notation')}</span>
      <input
        type="checkbox"
        role="switch"
        aria-describedby="settings-native-hint"
        checked={snapshot.layout.native_notation}
        onchange={(event) => send({ type: 'SetNativeNotation', on: event.currentTarget.checked })}
      />
    </label>
    <p id="settings-native-hint" class="muted small">{t('settings_native_notation_hint')}</p>
  </section>

  <SyncCard sync={snapshot.sync} refused={syncRefused} host={syncHost} />

  <section aria-labelledby="settings-language">
    <h2 id="settings-language">{t('settings_language')}</h2>
    <div role="radiogroup" aria-labelledby="settings-language">
      {#each LANGUAGES as [tag, label] (tag)}
        <label class="line choice">
          <input
            type="radio"
            name="language"
            checked={snapshot.language === tag}
            onchange={() => send({ type: 'SetLanguage', tag, chosen: true })}
          />
          <span class="grow">{t(label)}</span>
        </label>
      {/each}
    </div>
  </section>

  <section aria-labelledby="settings-sets">
    <h2 id="settings-sets">{t('settings_sets')}</h2>
    <div class="buttons">
      <button type="button" class="tonal" onclick={() => send({ type: 'ExportSets' })}>
        <Icon name="share" />{t('settings_export')}
      </button>
      <button type="button" class="tonal" onclick={() => send({ type: 'ImportRequested' })}>
        <Icon name="add" />{t('settings_import')}
      </button>
    </div>
    {#if settings.export !== null}
      <p class:error={settings.export.type === 'Failed'} role="status">
        {settings.export.type === 'Exported'
          ? t('settings_exported')
          : t('settings_export_failed', settings.export.detail)}
      </p>
    {/if}
    {#if settings.import_status !== null}
      <p class:error={settings.import_status.type === 'Failed'} role="status">
        {settings.import_status.type === 'Imported'
          ? t('settings_imported')
          : t('settings_import_failed', importErrorText(settings.import_status.error))}
      </p>
    {/if}
  </section>

  <section aria-labelledby="settings-storage">
    <h2 id="settings-storage">{t('web_storage')}</h2>
    {#if install}
      <p class="hint" role="note">{t('web_install_hint')}</p>
    {/if}
    {#if kept !== null}
      <p>{t('web_storage_used', formatBytes(kept.usage), formatBytes(kept.quota))}</p>
      <p class="muted">{t(kept.persisted ? 'web_storage_kept' : 'web_storage_not_kept')}</p>
      {#if !kept.persisted}
        <div class="buttons">
          <button type="button" class="tonal" onclick={keepNow}>{t('web_storage_keep')}</button>
        </div>
      {/if}
    {/if}
  </section>

  <section aria-labelledby="settings-maintenance">
    <h2 id="settings-maintenance">{t('settings_maintenance')}</h2>
    <dl>
      <dt>{t('settings_indexed')}</dt>
      <dd>{settings.indexed_count}</dd>
      <dt>{t('settings_no_text')}</dt>
      <dd>{settings.no_text_count}</dd>
      <dt>{t('settings_last_scan')}</dt>
      <dd>
        {scan === null
          ? t('settings_no_scan')
          : t('settings_scan_summary', scan.added, scan.updated, scan.moved, scan.deleted)}
      </dd>
      {#if scan !== null && scan.conflicts > 0}
        <dt>{t('settings_conflicts')}</dt>
        <dd>{scan.conflicts}</dd>
      {/if}
      {#if scan !== null && scan.failures > 0}
        <dt>{t('settings_failures')}</dt>
        <dd>{scan.failures}</dd>
      {/if}
    </dl>
    {#if settings.no_text_count > 0}
      <p class="muted small">{t('settings_no_text_hint')}</p>
    {/if}
    <div class="buttons">
      <button
        type="button"
        class="tonal"
        disabled={!snapshot.rescan_enabled}
        onclick={() => send({ type: 'Rescan' })}
      >
        {t('library_scan')}
      </button>
    </div>
  </section>

  <section aria-labelledby="settings-about">
    <h2 id="settings-about">{t('settings_about')}</h2>
    <p class="muted">{t('settings_local_note')}</p>
    <div class="buttons">
      <button type="button" class="text" onclick={() => send({ type: 'OpenPrivacyPolicy' })}>
        {t('settings_privacy_policy')}
      </button>
      <!-- Written at build time by scripts/third-party-licenses.mjs. -->
      <a class="text" href="/third-party-licenses.txt" target="_blank" rel="noopener">
        {t('settings_licenses')}
      </a>
    </div>
  </section>
</main>

<style>
  .settings {
    box-sizing: border-box;
    display: grid;
    gap: var(--space-m);
    max-width: 45rem;
    min-height: 100dvh;
    margin: 0 auto;
    padding: var(--space-s) var(--space-m) var(--space-l);
    outline: none;
  }
  h1 {
    margin: 0;
    font-size: var(--text-l);
  }
  section {
    display: grid;
    gap: var(--space-s);
    padding: var(--space-m) var(--space-l);
    border-radius: var(--radius);
    background: var(--surface);
  }
  h2 {
    margin: 0;
    color: var(--accent);
    font-size: 1rem;
  }
  p {
    margin: 0;
  }
  .line {
    display: flex;
    align-items: center;
    gap: var(--space-m);
    min-height: 48px;
  }
  .grow {
    flex: 1;
    min-width: 0;
    overflow-wrap: anywhere;
  }
  .choice {
    cursor: pointer;
  }
  .choice input[type='radio'] {
    width: 20px;
    height: 20px;
    margin: 0;
    accent-color: var(--accent);
  }
  .buttons {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: var(--space-s);
  }
  a.text {
    display: inline-flex;
    align-items: center;
    min-height: 48px;
    padding: 0 var(--space-m);
    color: var(--accent);
    font-weight: 600;
    text-decoration: none;
  }
  .hint {
    padding: var(--space-s) var(--space-m);
    border-radius: var(--radius);
    background: var(--accent-soft);
  }
  dl {
    display: grid;
    grid-template-columns: 1fr auto;
    gap: var(--space-s) var(--space-m);
    margin: 0;
  }
  dd {
    margin: 0;
    text-align: end;
  }
  .small {
    font-size: var(--text-s);
  }
  button:disabled {
    opacity: 0.5;
    cursor: default;
  }
</style>
