<script lang="ts">
  // "Import scores from a ZIP": a link for Notae to download, and keep up to date if asked, or a ZIP
  // file to choose. Setup and the Library sheet show it; App owns the file chooser and the dialogs.
  import { t } from '../lib/i18n';
  import { linkAddress } from '../worker/link';

  let {
    onChoose,
    onDownload,
  }: { onChoose: () => void; onDownload: (url: string, keepUpdated: boolean) => void } = $props();

  let link = $state('');
  let keepUpdated = $state(true);
  const address = $derived(linkAddress(link));

  function download(event: SubmitEvent): void {
    event.preventDefault();
    if (address !== null) onDownload(address, keepUpdated);
  }
</script>

<section class="zip">
  <h2>{t('zip_import')}</h2>
  <form onsubmit={download}>
    <h3>{t('zip_from_link')}</h3>
    <!-- Text, not url: a link typed without https:// is fine (linkAddress adds it). -->
    <input
      type="text"
      inputmode="url"
      autocomplete="off"
      autocapitalize="off"
      spellcheck="false"
      enterkeyhint="go"
      placeholder={t('zip_link_hint')}
      aria-label={t('zip_link_hint')}
      bind:value={link}
    />
    <label class="switch">
      <span>
        <span>{t('link_keep_updated')}</span>
        <small>{t('link_keep_updated_hint')}</small>
      </span>
      <input type="checkbox" role="switch" bind:checked={keepUpdated} />
    </label>
    <button type="submit" class="primary" disabled={address === null}>
      {t('link_download')}
    </button>
  </form>
  <button type="button" class="primary" onclick={onChoose}>{t('zip_choose')}</button>
</section>

<style>
  .zip,
  form {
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
  input[type='text'] {
    box-sizing: border-box;
    width: 100%;
    min-height: 48px;
    padding: 0 var(--space-m);
    border: 1px solid var(--text-muted);
    border-radius: var(--radius);
    background: var(--surface);
    color: var(--text);
    font: inherit;
  }
  .switch {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: var(--space-m);
  }
  .switch > span {
    display: grid;
    gap: var(--space-xs);
  }
  .switch small {
    color: var(--text-muted);
    font-size: 0.875rem;
  }
  .switch input {
    width: 24px;
    height: 24px;
    accent-color: var(--accent);
  }
  button:disabled {
    opacity: 0.5;
    cursor: default;
  }
</style>
