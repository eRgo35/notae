<script lang="ts">
  // The welcome (T7, WelcomeScreen.kt): no library is open yet. "Where are your scores?" offers three cards: a folder
  // (Chrome, Edge), a link (its address field opens under it) and a ZIP file. "Already use Notae?" offers Join sync
  // (sync's own card in a dialog; not while sync is on) and Restore a backup (an .ntz file, by the same chooser).
  // Two columns in a wide window: the welcome beside the cards.
  import type { SetupScreen, SyncError, SyncInfo } from '../lib/core/types';
  import { setupErrorText } from '../lib/format';
  import { t } from '../lib/i18n';
  import type { StringKey } from '../lib/strings.gen';
  import { needsInstall } from '../lib/storage';
  import Icon from './Icon.svelte';
  import LinkForm from './LinkForm.svelte';
  import Modal from './Modal.svelte';
  import SyncCard, { type SyncHost } from './SyncCard.svelte';
  import { pickFolder } from './ZipImportSheet.svelte';

  let {
    setup,
    sync,
    syncRefused,
    syncHost,
    onChoose,
    onFolder,
    onFolderFailed,
    onDownload,
  }: {
    setup: SetupScreen;
    sync: SyncInfo;
    syncRefused: SyncError | null;
    syncHost: SyncHost;
    onChoose: () => void;
    onFolder: (folder: FileSystemDirectoryHandle) => void;
    onFolderFailed: (error: unknown) => void;
    onDownload: (url: string, keepUpdated: boolean) => void;
  } = $props();

  const folders = 'showDirectoryPicker' in window;
  let linkOpen = $state(false);
  let joining = $state(false);
</script>

{#snippet card(
  icon: 'folder' | 'link' | 'archive' | 'sync' | 'document',
  title: StringKey,
  hint: StringKey,
  onclick: () => void,
  expanded?: boolean,
)}
  <button type="button" class="card" {onclick} aria-expanded={expanded}>
    <span class="mark"><Icon name={icon} /></span>
    <span class="text">
      <span class="name">{t(title)}</span>
      <span class="muted">{t(hint)}</span>
    </span>
    <Icon name={expanded ? 'down' : 'next'} />
  </button>
{/snippet}

<main class="welcome">
  <div class="intro">
    <span class="logo"><Icon name="library" /></span>
    {#if setup.type === 'PermissionLost'}
      <h1>{t('setup_reconnect_title')}</h1>
      <p class="message">{t('setup_reconnect_body', setup.folder)}</p>
    {:else}
      <h1>{t('setup_welcome_title')}</h1>
      <p class="message">{t('setup_tagline')}</p>
    {/if}
  </div>
  <div class="choices">
    {#if needsInstall()}
      <!-- A Safari tab's data does not carry over into the installed app: install before the library comes in. -->
      <p class="hint" role="note">{t('web_install_hint')}</p>
    {/if}
    {#if setup.type === 'Error'}
      <p class="error" role="alert">{setupErrorText(setup.error)}</p>
    {/if}
    <section aria-labelledby="welcome-sources">
      <h2 id="welcome-sources">{t('setup_sources')}</h2>
      {#if folders}
        {@render card('folder', 'web_source_folder_title', 'web_source_folder_hint', () =>
          pickFolder(onFolder, onFolderFailed),
        )}
      {/if}
      {@render card(
        'link',
        'settings_source_link_title',
        'settings_source_link_hint',
        () => (linkOpen = !linkOpen),
        linkOpen,
      )}
      {#if linkOpen}
        <div class="link"><LinkForm {onDownload} /></div>
      {/if}
      {@render card('archive', 'settings_source_zip_title', 'settings_source_zip_hint', onChoose)}
    </section>
    <section aria-labelledby="welcome-already">
      <h2 id="welcome-already">{t('setup_already')}</h2>
      <div class="pair">
        {#if sync.phase === 'Off'}
          {@render card('sync', 'setup_join_sync', 'setup_join_sync_hint', () => (joining = true))}
        {/if}
        {@render card('document', 'setup_restore', 'setup_restore_hint', onChoose)}
      </div>
    </section>
  </div>
</main>

<Modal open={joining} title={t('setup_join_sync')} onClose={() => (joining = false)}>
  <SyncCard {sync} refused={syncRefused} host={syncHost} />
  <div class="actions">
    <button type="button" class="text" onclick={() => (joining = false)}>{t('dismiss')}</button>
  </div>
</Modal>

<style>
  .welcome {
    box-sizing: border-box;
    display: grid;
    align-content: center;
    gap: var(--space-l);
    max-width: 32rem;
    min-height: 100dvh;
    margin: 0 auto;
    padding: var(--space-l) var(--space-m);
  }
  .logo {
    display: grid;
    place-items: center;
    width: 64px;
    height: 64px;
    border-radius: 18px;
    background: var(--accent-soft);
    color: var(--accent);
  }
  .intro {
    display: grid;
    align-content: center;
    gap: var(--space-m);
    justify-items: start;
  }
  h1 {
    margin: var(--space-s) 0 0;
    font-size: 2rem;
    font-weight: 600;
    letter-spacing: -0.5px;
  }
  .intro .message {
    color: var(--text-muted);
    font-size: var(--text-m);
  }
  .choices,
  section {
    display: grid;
    gap: 10px;
  }
  .choices {
    gap: var(--space-m);
  }
  h2 {
    margin: 0;
    padding: 0 var(--space-s);
    color: var(--accent);
    font-size: var(--text-s);
    font-weight: 600;
  }
  .card {
    display: flex;
    align-items: center;
    gap: var(--space-m);
    min-height: 72px;
    padding: var(--space-m) 18px;
    border: none;
    border-radius: 24px;
    background: var(--surface);
    color: var(--text);
    font: inherit;
    text-align: start;
    cursor: pointer;
  }
  /* Hovered as the sidebar's rows are; the icon's circle swaps colours with the card so it stays. */
  .card:hover {
    background: var(--field);
  }
  .card:hover .mark {
    background: var(--surface);
  }
  .card > :global(svg:last-child) {
    color: var(--text-muted);
  }
  .mark {
    display: grid;
    flex: none;
    place-items: center;
    width: 46px;
    height: 46px;
    border-radius: 50%;
    background: var(--field);
    color: var(--accent);
  }
  .text {
    display: grid;
    flex: 1;
    gap: 2px;
    min-width: 0;
  }
  .name {
    font-weight: 600;
  }
  .text .muted {
    font-size: var(--text-s);
    line-height: 1.4;
  }
  .link {
    padding: var(--space-m) 18px;
    border-radius: 24px;
    background: var(--surface);
  }
  .pair {
    display: grid;
    gap: 10px;
  }
  .hint {
    margin: 0;
    padding: var(--space-s) var(--space-m);
    border-radius: var(--radius);
    background: var(--accent-soft);
    line-height: 1.5;
  }
  /* A wide window: the welcome on the left, the cards on the right (T7). */
  @media (min-width: 960px) {
    .welcome {
      grid-template-columns: minmax(0, 520px) minmax(0, 1fr);
      gap: 0;
      max-width: 1280px;
      padding: var(--space-l) 72px;
    }
    .intro {
      padding-right: 48px;
    }
    h1 {
      font-size: 42px;
    }
    .pair {
      grid-template-columns: 1fr 1fr;
    }
  }
</style>
