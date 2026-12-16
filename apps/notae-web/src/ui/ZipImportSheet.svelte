<script module lang="ts">
  /**
   * Asks for a folder (Chrome, Edge) and gives it to [onFolder]; a cancelled picker is no error, any other failure
   * goes to [onFailed].
   */
  export async function pickFolder(
    onFolder: (folder: FileSystemDirectoryHandle) => void,
    onFailed: (error: unknown) => void,
  ): Promise<void> {
    try {
      onFolder(await window.showDirectoryPicker({ mode: 'read' }));
    } catch (error) {
      if (error instanceof DOMException && error.name === 'AbortError') return;
      onFailed(error);
    }
  }
</script>

<script lang="ts">
  // "Import scores from a ZIP": a link for Notae to download, and keep up to date if asked, or a ZIP
  // file to choose. The Library sheet shows it; App owns the file chooser and the dialogs.
  import { t } from '../lib/i18n';
  import LinkForm from './LinkForm.svelte';

  let {
    onChoose,
    onFolder,
    onFolderFailed,
    onDownload,
  }: {
    onChoose: () => void;
    onFolder: (folder: FileSystemDirectoryHandle) => void;
    onFolderFailed: (error: unknown) => void;
    onDownload: (url: string, keepUpdated: boolean) => void;
  } = $props();
</script>

<section class="zip">
  <h2>{t('zip_import')}</h2>
  <h3>{t('zip_from_link')}</h3>
  <LinkForm {onDownload} />
  <button type="button" class="primary" onclick={onChoose}>{t('zip_choose')}</button>
  {#if 'showDirectoryPicker' in window}
    <button type="button" class="text" onclick={() => pickFolder(onFolder, onFolderFailed)}>
      {t('setup_choose_folder')}
    </button>
  {/if}
</section>

<style>
  .zip {
    display: grid;
    gap: var(--space-m);
  }
  .zip h2 {
    margin: 0;
    font-size: var(--text-m);
  }
  h3 {
    margin: 0;
    font-size: 1rem;
    color: var(--accent);
  }
  button:disabled {
    opacity: 0.5;
    cursor: default;
  }
</style>
