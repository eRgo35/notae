<script lang="ts">
  // A link for Notae to download, and keep up to date if asked: the address, Keep updated and Download. The Library
  // sheet, the welcome's Link card and the Library page of Settings show it.
  import { t } from '../lib/i18n';
  import { linkAddress } from '../worker/link';

  let { onDownload }: { onDownload: (url: string, keepUpdated: boolean) => void } = $props();

  let link = $state('');
  let keepUpdated = $state(true);
  const address = $derived(linkAddress(link));

  function download(event: SubmitEvent): void {
    event.preventDefault();
    if (address !== null) onDownload(address, keepUpdated);
  }
</script>

<form onsubmit={download}>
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

<style>
  form {
    display: grid;
    gap: var(--space-m);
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
    cursor: pointer;
  }
  .switch > span {
    display: grid;
    gap: var(--space-xs);
  }
  .switch small {
    color: var(--text-muted);
    font-size: 0.875rem;
  }
  button:disabled {
    opacity: 0.5;
    cursor: default;
  }
</style>
