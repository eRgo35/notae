<script lang="ts">
  import { CoreClient, unsupported } from './lib/core/client';
  import type { Action, Effect, Snapshot } from './lib/core/types';
  import { t } from './lib/i18n';
  import type { FromWorker, ImportState, LinkStatus } from './lib/protocol';
  import { acquireTab, type Guard } from './lib/tab-guard';
  import Blocked from './ui/Blocked.svelte';
  import LibrarySheet from './ui/LibrarySheet.svelte';
  import Loading from './ui/Loading.svelte';
  import Setup from './ui/Setup.svelte';
  import TransferProgress from './ui/TransferProgress.svelte';

  type Block = { message: string; action: 'take_over' | 'reload' | null };

  let block = $state<Block | null>(null);
  let snapshot = $state.raw<Snapshot | null>(null);
  /** The ZIP import in progress, or why the last one failed. */
  let importState = $state<ImportState | null>(null);
  let importDialog = $state<HTMLDialogElement>();
  /** The link the library is kept up to date from, and how its last check went. */
  let link = $state<LinkStatus | null>(null);
  let librarySheet = $state(false);
  let fileInput: HTMLInputElement;
  let replaceDialog: HTMLDialogElement;
  /** The file waiting for the user to confirm it replaces the library. */
  let chosen = $state<File | null>(null);
  let client: CoreClient | null = null;
  let guard: Guard | null = null;
  /** The generation folder under `notae-library/` the library's files are in. */
  let libraryDir: string | null = null;

  async function open(): Promise<void> {
    if (unsupported()) {
      block = { message: t('web_unsupported'), action: null };
      return;
    }
    guard = await acquireTab();
    guard.onTaken(() => stop({ message: t('web_taken_over'), action: 'reload' }));
    if (guard.state === 'held') run();
    else block = { message: t('web_other_tab'), action: 'take_over' };
  }

  function run(): void {
    block = null;
    client = CoreClient.start(onMessage);
  }

  function stop(next: Block): void {
    client?.stop();
    client = null;
    snapshot = null;
    importState = null;
    link = null;
    block = next;
  }

  async function takeOver(): Promise<void> {
    await guard?.takeOver();
    run();
  }

  function onMessage(m: FromWorker): void {
    switch (m.type) {
      case 'snapshot':
        snapshot = m.snapshot;
        break;
      case 'effect':
        void runEffect(m.effect);
        break;
      case 'library':
        libraryDir = m.dir;
        break;
      case 'import':
        importState = m.state;
        break;
      case 'link':
        link = m.status;
        break;
      case 'storageBusy':
        console.log('DEBUG storageBusy');
        break;
      case 'fatal':
        stop({ message: t('web_failed', m.message), action: 'reload' });
        break;
    }
  }

  function importZip(file: File): void {
    client?.send({ type: 'importZip', file });
  }

  /** Opens the file chooser; with a library open, the chosen ZIP replaces it only once the user says so. */
  function chooseZip(): void {
    librarySheet = false;
    fileInput.value = '';
    fileInput.click();
  }

  function zipChosen(): void {
    const file = fileInput.files?.[0];
    if (file === undefined) return;
    if (snapshot?.screen.type !== 'Library') {
      importZip(file);
      return;
    }
    chosen = file;
    replaceDialog.showModal();
  }

  function replace(): void {
    const file = chosen;
    replaceDialog.close();
    if (file !== null) importZip(file);
  }

  function downloadLink(url: string, keepUpdated: boolean): void {
    librarySheet = false;
    client?.send({ type: 'downloadLink', url, keepUpdated });
  }

  function dispatch(action: Action): void {
    client?.send({ type: 'dispatch', action });
  }

  /** Back in the tab: the Worker checks the link if an hour has passed. */
  function visibilityChanged(): void {
    if (document.visibilityState === 'visible') client?.send({ type: 'checkLink', manual: false });
  }

  function linkErrorText(reason: (ImportState & { kind: 'linkFailed' })['reason']): string {
    switch (reason) {
      case 'offline':
        return t('link_error_offline');
      case 'not_zip':
        return t('link_error_not_zip');
      case 'no_space':
        return t('zip_error_no_space');
      case 'http':
        return t('link_error_http');
    }
  }

  function importText(state: ImportState): string {
    switch (state.kind) {
      case 'unpacking':
        return t('zip_unpacking', state.name);
      case 'downloading':
        return t('link_downloading', state.name);
      case 'linkFailed':
        return linkErrorText(state.reason);
      case 'failed':
        switch (state.reason) {
          case 'not_zip':
            return t('zip_error_not_zip');
          case 'no_pdfs':
            return t('zip_error_no_pdfs');
          case 'no_space':
            return t('zip_error_no_space');
          case 'unreadable':
            return t('zip_error_unreadable', state.detail ?? '');
        }
    }
  }

  const importFailed = (state: ImportState | null) =>
    state?.kind === 'failed' || state?.kind === 'linkFailed';

  function chooseAnother(): void {
    importDialog?.close();
    chooseZip();
  }

  function openInBrowser(url: string): void {
    importDialog?.close();
    window.open(url, '_blank', 'noopener');
  }

  function tryAgain(url: string, keepUpdated: boolean): void {
    importDialog?.close();
    downloadLink(url, keepUpdated);
  }

  $effect(() => {
    if (importDialog === undefined) return;
    if (importState !== null && !importDialog.open) importDialog.showModal();
    if (importState === null && importDialog.open) importDialog.close();
  });

  async function runEffect(effect: Effect): Promise<void> {
    switch (effect.type) {
      case 'OpenUrl':
        window.open(effect.url, '_blank', 'noopener');
        break;
      case 'OpenPdf':
        // Only with "open scores in the system app": the browser's own PDF viewer.
        try {
          if (libraryDir === null) throw new Error('no library');
          window.open(await pdfUrl(libraryDir, effect.relative_path), '_blank', 'noopener');
          client?.send({ type: 'pdfOpened', error: null });
        } catch (error) {
          client?.send({ type: 'pdfOpened', error: { type: 'Platform', detail: String(error) } });
        }
        break;
      case 'PickLibraryRoot':
        librarySheet = true;
        break;
      default:
        console.warn('notae: not on the web yet', effect.type);
    }
  }

  async function pdfUrl(dir: string, relativePath: string): Promise<string> {
    let folder = await (await navigator.storage.getDirectory()).getDirectoryHandle('notae-library');
    const parts = [dir, ...relativePath.split('/')];
    const name = parts.pop() ?? '';
    for (const part of parts) folder = await folder.getDirectoryHandle(part);
    const file = await (await folder.getFileHandle(name)).getFile();
    return URL.createObjectURL(new Blob([file], { type: 'application/pdf' }));
  }

  void open();
</script>

{#if block !== null}
  <Blocked
    message={block.message}
    action={block.action === 'take_over'
      ? t('web_take_over')
      : block.action === 'reload'
        ? t('web_reload')
        : null}
    onAction={block.action === 'take_over' ? takeOver : () => location.reload()}
  />
{:else if snapshot === null || snapshot.screen.type === 'Loading'}
  <Loading />
{:else if snapshot.screen.type === 'Setup'}
  <Setup setup={snapshot.screen.setup} onChoose={chooseZip} onDownload={downloadLink} />
{:else if snapshot.screen.type === 'Library'}
  <!-- A stand-in until Tasks 10 and 12 build the Library screen and the viewer. -->
  <main class="screen">
    <div class="toolbar">
      <h1>{t('web_library')}</h1>
      <button type="button" class="text" onclick={() => (librarySheet = true)}>
        {t('web_library')}
      </button>
    </div>
    {#if snapshot.viewer !== null}
      <section aria-label={snapshot.viewer.row.title}>
        <h2>{snapshot.viewer.row.title}</h2>
        <button type="button" class="text" onclick={() => dispatch({ type: 'CloseViewer' })}>
          {t('dismiss')}
        </button>
      </section>
    {:else}
      <ul>
        {#each snapshot.rows as row (row.selection_id)}
          <li>
            <button
              type="button"
              class="text"
              onclick={() =>
                dispatch({
                  type: 'OpenPdf',
                  relative_path: row.relative_path,
                  note_key: row.note_key,
                  item_id: null,
                })}
            >
              {row.title}
            </button>
          </li>
        {/each}
      </ul>
    {/if}
  </main>
  <LibrarySheet
    open={librarySheet}
    name={snapshot.settings.library_name}
    {link}
    rescanEnabled={snapshot.rescan_enabled}
    onClose={() => (librarySheet = false)}
    onCheck={() => client?.send({ type: 'checkLink', manual: true })}
    onStop={() => client?.send({ type: 'stopLink' })}
    onRescan={() => dispatch({ type: 'Rescan' })}
    onChoose={chooseZip}
    onDownload={downloadLink}
  />
{/if}
<!-- Search arrives in Task 10. -->

<svelte:document onvisibilitychange={visibilityChanged} />

<input
  bind:this={fileInput}
  type="file"
  accept=".zip,application/zip"
  hidden
  onchange={zipChosen}
/>

<dialog bind:this={replaceDialog} onclose={() => (chosen = null)}>
  <h2>{t('zip_replace_question', chosen?.name ?? '')}</h2>
  <p class="message">{t('zip_replace_detail')}</p>
  <div class="actions">
    <button type="button" class="text" onclick={() => replaceDialog.close()}>
      {t('set_cancel')}
    </button>
    <button type="button" class="primary" onclick={replace}>{t('zip_replace')}</button>
  </div>
</dialog>

<dialog
  bind:this={importDialog}
  aria-busy={importFailed(importState) ? undefined : true}
  oncancel={(event) => {
    if (!importFailed(importState)) event.preventDefault();
  }}
  onclose={() => (importState = null)}
>
  {#if importState !== null}
    <p class="message" role={importFailed(importState) ? 'alert' : 'status'}>
      {importText(importState)}
    </p>
    {#if importState.kind === 'downloading'}
      <TransferProgress read={importState.read} total={importState.total} />
    {:else if importState.kind === 'failed'}
      <div class="actions">
        <button type="button" class="text" onclick={() => importDialog?.close()}>
          {t('dismiss')}
        </button>
        <button type="button" class="primary" onclick={chooseAnother}>
          {t('zip_choose_another')}
        </button>
      </div>
    {:else if importState.kind === 'linkFailed'}
      {@const failed = importState}
      <div class="actions">
        <button type="button" class="text" onclick={() => importDialog?.close()}>
          {t('dismiss')}
        </button>
        {#if failed.reason === 'not_zip'}
          <!-- A cloud drive's sharing page, not the file: the browser can download it. -->
          <button type="button" class="primary" onclick={() => openInBrowser(failed.url)}>
            {t('zip_open_browser')}
          </button>
        {:else}
          <button
            type="button"
            class="primary"
            onclick={() => tryAgain(failed.url, failed.keepUpdated)}
          >
            {t('link_try_again')}
          </button>
        {/if}
      </div>
    {/if}
  {/if}
</dialog>

<style>
  .toolbar {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: var(--space-m);
  }
  ul {
    margin: 0;
    padding: 0;
    list-style: none;
  }
</style>
