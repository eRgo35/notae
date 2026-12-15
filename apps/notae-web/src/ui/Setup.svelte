<script lang="ts">
  // No library is open yet. The web takes its library from a ZIP file, a link or (Chrome, Edge) a folder.
  import type { SetupScreen } from '../lib/core/types';
  import { setupErrorText } from '../lib/format';
  import { t } from '../lib/i18n';
  import { needsInstall } from '../lib/storage';
  import ZipImportSheet from './ZipImportSheet.svelte';

  let {
    setup,
    onChoose,
    onFolder,
    onFolderFailed,
    onDownload,
  }: {
    setup: SetupScreen;
    onChoose: () => void;
    onFolder: (folder: FileSystemDirectoryHandle) => void;
    onFolderFailed: (error: unknown) => void;
    onDownload: (url: string, keepUpdated: boolean) => void;
  } = $props();
</script>

<main class="screen">
  {#if setup.type === 'PermissionLost'}
    <h1>{t('setup_reconnect_title')}</h1>
    <p class="message">{t('setup_reconnect_body', setup.folder)}</p>
  {:else}
    <h1>{t('setup_welcome_title')}</h1>
    <p class="message">{t('web_setup_intro')}</p>
  {/if}
  {#if needsInstall()}
    <!-- A Safari tab's data does not carry over into the installed app: install before the library comes in. -->
    <p class="hint" role="note">{t('web_install_hint')}</p>
  {/if}
  <ul class="features">
    <li>
      <strong>{t('web_setup_files')}</strong>
      <span>{t('web_setup_files_detail')}</span>
    </li>
    <li>
      <strong>{t('setup_feature_search')}</strong>
      <span>{t('setup_feature_search_detail')}</span>
    </li>
  </ul>
  {#if setup.type === 'Error'}
    <p class="error" role="alert">{setupErrorText(setup.error)}</p>
  {/if}
  <ZipImportSheet {onChoose} {onFolder} {onFolderFailed} {onDownload} />
</main>

<style>
  .hint {
    margin: 0;
    padding: var(--space-s) var(--space-m);
    border-radius: var(--radius);
    background: var(--accent-soft);
    line-height: 1.5;
  }
  .features {
    list-style: none;
    padding: 0;
    margin: 0;
    display: grid;
    gap: var(--space-m);
  }
  .features li {
    display: grid;
    gap: var(--space-xs);
  }
  .features span {
    color: var(--text-muted);
  }
</style>
