<script lang="ts">
  import { CoreClient, unsupported } from './lib/core/client';
  import type { Effect, Snapshot } from './lib/core/types';
  import { t } from './lib/i18n';
  import type { FromWorker, ImportState } from './lib/protocol';
  import { acquireTab, type Guard } from './lib/tab-guard';
  import Blocked from './ui/Blocked.svelte';
  import Loading from './ui/Loading.svelte';
  import Setup from './ui/Setup.svelte';

  type Block = { message: string; action: 'take_over' | 'reload' | null };

  let block = $state<Block | null>(null);
  let snapshot = $state.raw<Snapshot | null>(null);
  /** The ZIP import in progress, or why the last one failed. */
  let importState = $state<ImportState | null>(null);
  let importDialog = $state<HTMLDialogElement>();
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

  function importText(state: ImportState): string {
    switch (state.kind) {
      case 'unpacking':
        return t('zip_unpacking', state.name);
      case 'downloading':
        return t('link_downloading', state.name);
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
        // Task 8 opens the ZIP import sheet here.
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
  <Setup setup={snapshot.screen.setup} onImport={importZip} />
{:else if snapshot.screen.type === 'Library'}
  <!-- A stand-in until Task 10 builds the Library screen: the scores' titles. -->
  <main class="screen">
    <h1>{t('web_library')}</h1>
    <ul>
      {#each snapshot.rows as row (row.selection_id)}
        <li>{row.title}</li>
      {/each}
    </ul>
  </main>
{/if}
<!-- Search and the viewer arrive in Tasks 9–12. -->

<dialog
  bind:this={importDialog}
  aria-busy={importState?.kind === 'failed' ? undefined : true}
  oncancel={(event) => {
    if (importState?.kind !== 'failed') event.preventDefault();
  }}
  onclose={() => (importState = null)}
>
  {#if importState !== null}
    <p class="message" role={importState.kind === 'failed' ? 'alert' : 'status'}>
      {importText(importState)}
    </p>
    {#if importState.kind === 'failed'}
      <div class="actions">
        <button type="button" class="text" onclick={() => importDialog?.close()}>
          {t('dismiss')}
        </button>
      </div>
    {/if}
  {/if}
</dialog>
