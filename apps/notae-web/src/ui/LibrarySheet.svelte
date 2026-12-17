<script lang="ts">
  // The Library sheet: the library's name, the link it is kept up to date from (how the last check
  // went, Check now, Stop updating), a ZIP or link to replace it with, and Scan library.
  import { closeDialog } from '../lib/motion';
  import { linkStatusText } from '../lib/format';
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
    onFolderFailed,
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
    onFolderFailed: (error: unknown) => void;
    onDownload: (url: string, keepUpdated: boolean) => void;
  } = $props();

  let dialog = $state<HTMLDialogElement>();

  $effect(() => {
    if (dialog === undefined) return;
    if (open && !dialog.open) dialog.showModal();
    if (!open && dialog.open) closeDialog(dialog);
  });
</script>

<dialog
  bind:this={dialog}
  aria-labelledby="library-sheet-title"
  oncancel={(event) => {
    event.preventDefault();
    if (dialog !== undefined) closeDialog(dialog);
  }}
  onclose={onClose}
>
  <h2 id="library-sheet-title">{name ?? t('web_library')}</h2>
  {#if link !== null}
    <section class="link">
      <p class="message">{t('link_updates_from', link.url)}</p>
      <p
        class:error={link.result === 'offline' || link.result === 'failed'}
        class="status"
        role="status"
      >
        {linkStatusText(link)}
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
  <ZipImportSheet {onChoose} {onFolder} {onFolderFailed} {onDownload} />
  <div class="actions">
    <button type="button" class="text" disabled={!rescanEnabled} onclick={onRescan}>
      {t('library_scan')}
    </button>
    <button type="button" class="text" onclick={() => dialog !== undefined && closeDialog(dialog)}>
      {t('dismiss')}
    </button>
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
