<script module lang="ts">
  import type { LayoutPrefs, LibraryView } from '../lib/core/types';
  import type { LinkStatus } from '../lib/protocol';
  import type { StringKey } from '../lib/strings.gen';

  /** The pages of Settings, in the list's order (SettingsPages.kt). */
  export type SettingsPage = 'library' | 'sync' | 'opening' | 'view' | 'general' | 'about';

  /** Where the library comes from and what the Library page asks of App: the link, the file chooser, a folder. */
  export type LibraryHost = {
    link: LinkStatus | null;
    check: () => void;
    stop: () => void;
    chooseZip: () => void;
    folder: (folder: FileSystemDirectoryHandle) => void;
    folderFailed: (error: unknown) => void;
    download: (url: string, keepUpdated: boolean) => void;
  };

  /** Opening scores as Android has them: Notae, Line by line (native notation) or Other app (the browser's viewer). */
  export const OPENINGS: StringKey[] = [
    'settings_open_in_notae',
    'settings_open_line_by_line',
    'settings_open_other_app',
  ];

  export function opening(layout: LayoutPrefs): number {
    if (layout.open_scores_in === 'SystemApp') return 2;
    return layout.native_notation ? 1 : 0;
  }

  export const VIEWS: [LibraryView, StringKey][] = [
    ['List', 'layout_compact'],
    ['Grid', 'layout_normal'],
    ['Relaxed', 'layout_relaxed'],
  ];

  export const LANGUAGES: ['' | 'en' | 'pl', StringKey][] = [
    ['', 'settings_language_system'],
    ['en', 'settings_language_english'],
    ['pl', 'settings_language_polish'],
  ];
</script>

<script lang="ts">
  // One page of Settings (SettingsPages.kt): Library (where the scores come from, only the chosen source with its
  // options; then the library's status and what is stored in this browser), Sync, Opening scores, Library view,
  // General (language, sets and favorites, Show the tour) and About Notae.
  import type { Action, Snapshot, SyncError } from '../lib/core/types';
  import { importErrorText, linkStatusText } from '../lib/format';
  import { t, tp } from '../lib/i18n';
  import { formatBytes, type StorageState } from '../lib/storage';
  import Icon from './Icon.svelte';
  import LinkForm from './LinkForm.svelte';
  import SyncCard, { type SyncHost } from './SyncCard.svelte';
  import TransferProgress from './TransferProgress.svelte';
  import { pickFolder } from './ZipImportSheet.svelte';

  let {
    page,
    snapshot,
    send,
    library,
    syncHost,
    syncRefused,
    kept,
    install,
    onKeep,
  }: {
    page: SettingsPage;
    snapshot: Snapshot;
    send: (action: Action) => void;
    library: LibraryHost;
    syncHost: SyncHost;
    syncRefused: SyncError | null;
    /** The browser's storage estimate and whether it keeps the data; null until known or where unknown. */
    kept: StorageState | null;
    install: boolean;
    onKeep: () => void;
  } = $props();

  const settings = $derived(snapshot.settings);
  const scan = $derived(settings.latest_scan);
  const link = $derived(library.link);

  type Source = 'folder' | 'link' | 'zip';
  /** A folder and a ZIP are both copied in once, and which it was is not kept: only a link is known. */
  const current = $derived<Source | null>(link !== null ? 'link' : null);
  /** The source the user picked here, to see its options; the library changes only when one of them is used. */
  let picked = $state<Source | null>(null);
  const source = $derived(picked ?? current);
  const folders = 'showDirectoryPicker' in window;

  const SOURCES: [Source, StringKey, StringKey, 'folder' | 'link' | 'archive'][] = [
    ['folder', 'web_source_folder_title', 'web_source_folder_hint', 'folder'],
    ['link', 'settings_source_link_title', 'settings_source_link_hint', 'link'],
    ['zip', 'settings_source_zip_title', 'settings_source_zip_hint', 'archive'],
  ];

  const problems = $derived(scan === null ? 0 : scan.conflicts + scan.failures);

  function chooseOpening(choice: number): void {
    if (choice === 2) {
      send({ type: 'SetOpenScoresIn', choice: 'SystemApp' });
      return;
    }
    send({ type: 'SetOpenScoresIn', choice: 'Notae' });
    send({ type: 'SetNativeNotation', on: choice === 1 });
  }

  function showTour(): void {
    send({ type: 'ShowTour' });
    // The tour shows over the library.
    send({ type: 'CloseSettings' });
  }
</script>

{#if page === 'library'}
  <p class="muted lead">{t('settings_library_source')}</p>
  <div class="card" role="radiogroup" aria-label={t('settings_library_source')}>
    {#each SOURCES as [id, title, hint, icon] (id)}
      {#if id !== 'folder' || folders}
        <div class="row source">
          <input
            type="radio"
            name="library-source"
            id="source-{id}"
            checked={current === id}
            onclick={(event) => {
              // Picking shows the source's options; the radio is checked once the library changes.
              event.preventDefault();
              picked = id;
            }}
          />
          <div class="grow">
            <label for="source-{id}" class="stack">
              <span class="name"><Icon name={icon} />{t(title)}</span>
              <span class="muted">{t(hint)}</span>
            </label>
            {#if source === id}
              <div class="options">
                {#if id === 'folder'}
                  <button
                    type="button"
                    class="tonal"
                    onclick={() => pickFolder(library.folder, library.folderFailed)}
                  >
                    {t('setup_choose_folder')}
                  </button>
                {:else if id === 'link' && link !== null}
                  <p class="address">{link.url}</p>
                  <p
                    class:error={link.result === 'offline' || link.result === 'failed'}
                    class="muted"
                    role="status"
                  >
                    {linkStatusText(link)}
                  </p>
                  {#if link.result === 'checking' && link.read > 0}
                    <TransferProgress read={link.read} total={link.total} />
                  {/if}
                  <div class="buttons">
                    <button
                      type="button"
                      class="tonal"
                      disabled={link.result === 'checking'}
                      onclick={library.check}
                    >
                      {t('link_check_now')}
                    </button>
                    <button type="button" class="tonal" onclick={library.stop}>
                      {t('link_stop')}
                    </button>
                  </div>
                {:else if id === 'link'}
                  <LinkForm onDownload={library.download} />
                {:else}
                  <button type="button" class="tonal" onclick={library.chooseZip}>
                    {t('zip_choose')}
                  </button>
                {/if}
              </div>
            {/if}
          </div>
        </div>
      {/if}
    {/each}
  </div>

  <h3>{t('settings_status')}</h3>
  <div class="card">
    <div class="row">
      <div class="grow">
        <span class="name">{t('settings_library_status')}</span>
        <span class="value">
          {t(
            'settings_pair',
            tp('library_scores', settings.indexed_count),
            problems === 0 ? t('settings_nothing_to_fix') : tp('settings_to_fix', problems),
          )}
        </span>
        <dl>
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
      </div>
    </div>
    <div class="row">
      <div class="grow">
        <span class="name">
          {link === null && settings.library_name
            ? t('settings_pair', t('web_storage_stored'), settings.library_name)
            : t('web_storage_stored')}
        </span>
        {#if install}
          <p class="hint" role="note">{t('web_install_hint')}</p>
        {/if}
        {#if kept !== null}
          <span class="muted">
            {t('web_storage_used', formatBytes(kept.usage), formatBytes(kept.quota))}
          </span>
          <p class="muted small">
            {t(kept.persisted ? 'web_storage_kept' : 'web_storage_not_kept')}
          </p>
          {#if !kept.persisted}
            <div class="buttons">
              <button type="button" class="tonal" onclick={onKeep}>
                {t('web_storage_keep')}
              </button>
            </div>
          {/if}
        {/if}
      </div>
    </div>
  </div>
{:else if page === 'sync'}
  <SyncCard sync={snapshot.sync} refused={syncRefused} host={syncHost} />
{:else if page === 'opening'}
  <div class="card">
    <div class="segments" role="radiogroup" aria-label={t('settings_opening_scores')}>
      {#each OPENINGS as label, choice (label)}
        <label>
          <input
            type="radio"
            name="opening-scores"
            checked={opening(snapshot.layout) === choice}
            onchange={() => chooseOpening(choice)}
          />
          <span>{t(label)}</span>
        </label>
      {/each}
    </div>
    <label class="row choice">
      <span class="grow">
        <span class="name">{t('settings_white_page')}</span>
        <span class="muted">{t('settings_white_page_hint')}</span>
      </span>
      <input
        type="checkbox"
        role="switch"
        checked={snapshot.layout.white_paper}
        onchange={(event) => send({ type: 'SetWhitePaper', on: event.currentTarget.checked })}
      />
    </label>
  </div>
{:else if page === 'view'}
  <div class="card">
    <h3 id="settings-layout">{t('viewer_view_layout')}</h3>
    <div class="segments" role="radiogroup" aria-labelledby="settings-layout">
      {#each VIEWS as [view, label] (view)}
        <label>
          <input
            type="radio"
            name="library-view"
            checked={snapshot.layout.library_view === view}
            onchange={() => send({ type: 'SetLibraryView', view })}
          />
          <span>{t(label)}</span>
        </label>
      {/each}
    </div>
    <p class="muted small">{t('settings_layout_hint')}</p>
  </div>
{:else if page === 'general'}
  <h3 id="settings-language">{t('settings_language')}</h3>
  <div class="card" role="radiogroup" aria-labelledby="settings-language">
    {#each LANGUAGES as [tag, label] (tag)}
      <label class="row choice">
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
  <h3>{t('settings_sets')}</h3>
  <div class="card">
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
  </div>
  <div class="card">
    <button type="button" class="row entry" onclick={showTour}>
      <span class="name grow">{t('settings_show_tour')}</span>
      <Icon name="next" />
    </button>
  </div>
{:else}
  <div class="card">
    <p class="muted">{t('settings_local_note')}</p>
    <p class="muted">{t('settings_version_value', __NOTAE_VERSION__)}</p>
    <div class="buttons">
      <button type="button" class="text" onclick={() => send({ type: 'OpenPrivacyPolicy' })}>
        {t('settings_privacy_policy')}
      </button>
      <button type="button" class="text" onclick={() => send({ type: 'OpenLicenses' })}>
        {t('settings_licenses')}
      </button>
    </div>
  </div>
{/if}

<style>
  p {
    margin: 0;
  }
  .lead {
    margin-bottom: var(--space-xs);
  }
  h3 {
    margin: var(--space-m) 0 0;
    padding: 0 var(--space-s);
    color: var(--accent);
    font-size: var(--text-s);
    font-weight: 600;
  }
  .card {
    display: grid;
    gap: 0;
    padding: var(--space-s) var(--space-l);
    border-radius: var(--radius);
    background: var(--surface);
  }
  .card > h3 {
    padding: var(--space-s) 0 0;
  }
  .card > .buttons,
  .card > p {
    margin: var(--space-s) 0;
  }
  .row {
    box-sizing: border-box;
    display: flex;
    align-items: center;
    gap: var(--space-m);
    min-height: 56px;
    padding: var(--space-s) 0;
  }
  .row + .row {
    border-top: 1px solid var(--line);
  }
  .source {
    align-items: flex-start;
  }
  .source input[type='radio'] {
    margin-top: 4px;
  }
  .grow {
    display: grid;
    gap: 2px;
    flex: 1;
    min-width: 0;
    overflow-wrap: anywhere;
  }
  .name {
    display: inline-flex;
    align-items: center;
    gap: var(--space-s);
    font-weight: 600;
  }
  .name :global(svg) {
    width: 20px;
    height: 20px;
    color: var(--accent);
  }
  .value {
    color: var(--accent);
  }
  .stack {
    display: grid;
    gap: 2px;
    cursor: pointer;
  }
  .choice {
    cursor: pointer;
  }
  input[type='radio'] {
    flex: none;
    width: 20px;
    height: 20px;
    margin: 0;
    accent-color: var(--accent);
  }
  .options {
    display: grid;
    justify-items: start;
    gap: var(--space-s);
    margin-top: var(--space-s);
  }
  .options > :global(form),
  .options > .address {
    justify-self: stretch;
  }
  .address {
    padding: var(--space-s) var(--space-m);
    border-radius: var(--radius);
    background: var(--field);
  }
  .buttons {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: var(--space-s);
  }
  .hint {
    padding: var(--space-s) var(--space-m);
    border-radius: var(--radius);
    background: var(--accent-soft);
  }
  dl {
    display: grid;
    grid-template-columns: 1fr auto;
    gap: var(--space-xs) var(--space-m);
    margin: var(--space-s) 0;
  }
  dt {
    color: var(--text-muted);
  }
  dd {
    margin: 0;
    text-align: end;
  }
  .small {
    font-size: var(--text-s);
  }
  /* A segmented choice: the options side by side in one pill, the chosen one filled. */
  .segments {
    display: flex;
    margin: var(--space-s) 0;
    padding: 4px;
    border-radius: 24px;
    background: var(--field);
  }
  .segments label {
    flex: 1;
    position: relative;
    cursor: pointer;
  }
  .segments input {
    position: absolute;
    inset: 0;
    width: 100%;
    height: 100%;
    margin: 0;
    opacity: 0;
    cursor: pointer;
  }
  .segments span {
    display: grid;
    place-items: center;
    min-height: 40px;
    padding: 0 var(--space-m);
    border-radius: 20px;
    text-align: center;
  }
  .segments input:checked + span {
    background: var(--surface);
    color: var(--accent);
    font-weight: 600;
    box-shadow: 0 1px 2px rgb(0 0 0 / 0.15);
  }
  .segments input:focus-visible + span {
    outline: 2px solid var(--accent);
    outline-offset: 2px;
  }
  button.entry {
    width: 100%;
    border: none;
    background: none;
    color: inherit;
    font: inherit;
    text-align: start;
    cursor: pointer;
  }
  button:disabled {
    opacity: 0.5;
    cursor: default;
  }
</style>
