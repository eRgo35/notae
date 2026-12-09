<script lang="ts">
  // The Library sheet: the library's name, the link it is kept up to date from (how the last check
  // went, Check now, Stop updating), a ZIP or link to replace it with, Scan library, and the
  // open-source licenses.
  import { language, t } from '../lib/i18n';
  import type { LinkStatus } from '../lib/protocol';
  import TransferProgress from './TransferProgress.svelte';
  import ZipImportSheet from './ZipImportSheet.svelte';

  let {
    open,
    name,
    link,
    rescanEnabled,
    onClose,
    onCheck,
    onStop,
    onRescan,
    onChoose,
    onDownload,
  }: {
    open: boolean;
    name: string | null;
    link: LinkStatus | null;
    rescanEnabled: boolean;
    onClose: () => void;
    onCheck: () => void;
    onStop: () => void;
    onRescan: () => void;
    onChoose: () => void;
    onDownload: (url: string, keepUpdated: boolean) => void;
  } = $props();

  let dialog = $state<HTMLDialogElement>();

  $effect(() => {
    if (dialog === undefined) return;
    if (open && !dialog.open) dialog.showModal();
    if (!open && dialog.open) dialog.close();
  });

  /** How long ago [at] was: "just now" under a minute, else "5 minutes ago", "2 hours ago"… */
  function ago(at: number): string {
    const seconds = (Date.now() - at) / 1000;
    if (seconds < 60) return t('link_just_now');
    const format = new Intl.RelativeTimeFormat(language(), { numeric: 'auto' });
    if (seconds < 3600) return format.format(-Math.floor(seconds / 60), 'minute');
    if (seconds < 86_400) return format.format(-Math.floor(seconds / 3600), 'hour');
    return format.format(-Math.floor(seconds / 86_400), 'day');
  }

  function statusText(status: LinkStatus): string {
    switch (status.result) {
      case 'checking':
        return t(status.read > 0 ? 'link_downloading_update' : 'link_checking');
      case 'up_to_date':
        return t('link_up_to_date', ago(status.checkedAt));
      case 'updated':
        return t('link_updated', ago(status.checkedAt));
      case 'waiting':
        return t('link_waiting');
      case 'offline':
        return t('link_check_offline');
      case 'failed':
        return t('link_check_failed');
    }
  }
</script>

<dialog bind:this={dialog} aria-labelledby="library-sheet-title" onclose={onClose}>
  <h2 id="library-sheet-title">{name ?? t('web_library')}</h2>
  {#if link !== null}
    <section class="link">
      <p class="message">{t('link_updates_from', link.url)}</p>
      <p
        class:error={link.result === 'offline' || link.result === 'failed'}
        class="status"
        role="status"
      >
        {statusText(link)}
      </p>
      {#if link.result === 'checking' && link.read > 0}
        <TransferProgress read={link.read} total={link.total} />
      {/if}
      <div class="row">
        <button
          type="button"
          class="primary"
          disabled={link.result === 'checking'}
          onclick={onCheck}
        >
          {t('link_check_now')}
        </button>
        <button type="button" class="text" onclick={onStop}>{t('link_stop')}</button>
      </div>
    </section>
  {/if}
  <ZipImportSheet {onChoose} {onDownload} />
  <div class="actions">
    <button type="button" class="text" disabled={!rescanEnabled} onclick={onRescan}>
      {t('library_scan')}
    </button>
    <button type="button" class="text" onclick={() => dialog?.close()}>{t('dismiss')}</button>
  </div>
  <!-- Written at build time by scripts/third-party-licenses.mjs. -->
  <a class="licenses" href="/third-party-licenses.txt" target="_blank" rel="noopener">
    {t('settings_licenses')}
  </a>
</dialog>

<style>
  .link {
    display: grid;
    gap: var(--space-s);
  }
  .status {
    margin: 0;
    color: var(--text-muted);
  }
  .status.error {
    color: var(--error);
  }
  .row {
    display: flex;
    flex-wrap: wrap;
    gap: var(--space-s);
  }
  .row .primary {
    align-self: auto;
  }
  button:disabled {
    opacity: 0.5;
    cursor: default;
  }
  .licenses {
    justify-self: start;
    color: var(--text-muted);
  }
</style>
