<script lang="ts">
  // The Library sheet: the library's name, the link it is kept up to date from (how the last check
  // went, Check now, Stop updating), a ZIP or link to replace it with, and Scan library.
  import { agoText } from '../lib/format';
  import { t } from '../lib/i18n';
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
    onFolder,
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
    onFolder: (folder: FileSystemDirectoryHandle) => void;
    onDownload: (url: string, keepUpdated: boolean) => void;
  } = $props();

  let dialog = $state<HTMLDialogElement>();

  $effect(() => {
    if (dialog === undefined) return;
    if (open && !dialog.open) dialog.showModal();
    if (!open && dialog.open) dialog.close();
  });

  /** Asks for a folder (Chrome, Edge); a cancelled picker is no error. */
  async function chooseFolder(): Promise<void> {
    try {
      onFolder(await window.showDirectoryPicker({ mode: 'read' }));
    } catch (error) {
      if (error instanceof DOMException && error.name === 'AbortError') return;
      console.warn('notae: cannot open the folder', error);
    }
  }

  function statusText(status: LinkStatus): string {
    switch (status.result) {
      case 'checking':
        return t(status.read > 0 ? 'link_downloading_update' : 'link_checking');
      case 'up_to_date':
        return t('link_up_to_date', agoText(status.checkedAt));
      case 'updated':
        return t('link_updated', agoText(status.checkedAt));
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
  {#if 'showDirectoryPicker' in window}
    <button type="button" class="primary" onclick={chooseFolder}>{t('setup_choose_folder')}</button>
  {/if}
  <div class="actions">
    <button type="button" class="text" disabled={!rescanEnabled} onclick={onRescan}>
      {t('library_scan')}
    </button>
    <button type="button" class="text" onclick={() => dialog?.close()}>{t('dismiss')}</button>
  </div>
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
</style>
