<script lang="ts">
  // No library is open yet. The web takes its library from a ZIP file or a link.
  import type { SetupError, SetupScreen } from '../lib/core/types';
  import { t } from '../lib/i18n';
  import ZipImportSheet from './ZipImportSheet.svelte';

  let {
    setup,
    onChoose,
    onDownload,
  }: {
    setup: SetupScreen;
    onChoose: () => void;
    onDownload: (url: string, keepUpdated: boolean) => void;
  } = $props();

  function errorText(error: SetupError): string {
    switch (error.type) {
      case 'Cancelled':
        return t('setup_error_cancelled');
      case 'NotADirectory':
        return t('setup_error_not_a_directory');
      case 'PermissionLost':
        return t('setup_error_permission_lost');
      case 'PermissionDenied':
        return t('setup_error_permission_denied');
      case 'Other':
        return t('setup_error_other', error.detail);
    }
  }
</script>

<main class="screen">
  {#if setup.type === 'PermissionLost'}
    <h1>{t('setup_reconnect_title')}</h1>
    <p class="message">{t('setup_reconnect_body', setup.folder)}</p>
  {:else}
    <h1>{t('setup_welcome_title')}</h1>
    <p class="message">{t('setup_intro')}</p>
  {/if}
  <ul class="features">
    <li>
      <strong>{t('setup_feature_files')}</strong>
      <span>{t('setup_feature_files_detail')}</span>
    </li>
    <li>
      <strong>{t('setup_feature_search')}</strong>
      <span>{t('setup_feature_search_detail')}</span>
    </li>
  </ul>
  {#if setup.type === 'Error'}
    <p class="error" role="alert">{errorText(setup.error)}</p>
  {/if}
  <ZipImportSheet {onChoose} {onDownload} />
</main>

<style>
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
