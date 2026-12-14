<script module lang="ts">
  import type { CoreClient } from '../lib/core/client';

  /** What the card asks of the Worker. */
  export type SyncHost = Pick<CoreClient, 'send' | 'syncWords' | 'syncQr' | 'decodeQr'>;
</script>

<script lang="ts">
  // Settings → Sync (SyncCard.kt). Off: what sync does, the server's address with Create code, the code words
  // with Join and Scan QR code, and why sync is off. On, or starting: the server, how the last round went,
  // Sync now, what syncs, Your code, Turn off sync and Delete data on the server. The words and the QR code are
  // secrets: asked for and shown only on a tap, kept in this component only, and dropped when they are hidden.
  import { tick } from 'svelte';
  import type { QrMatrix, QrPayload, SyncError, SyncInfo, SyncKinds } from '../lib/core/types';
  import { agoText, syncErrorText } from '../lib/format';
  import { t } from '../lib/i18n';
  import type { ToWorker } from '../lib/protocol';
  import type { StringKey } from '../lib/strings.gen';
  import Modal from './Modal.svelte';
  import QrCode from './QrCode.svelte';
  import QrScan from './QrScan.svelte';

  let {
    sync,
    refused,
    host,
  }: {
    sync: SyncInfo;
    /** Why the last Create or Join did not begin. */
    refused: SyncError | null;
    host: SyncHost;
  } = $props();

  const KINDS: [Exclude<keyof SyncKinds, 'everything'>, StringKey][] = [
    ['favorites', 'sync_kind_favorites'],
    ['sets', 'sync_kind_sets'],
    ['score_notes', 'sync_kind_score_notes'],
    ['drawings', 'sync_kind_drawings'],
    ['recent', 'sync_kind_recent'],
    ['settings', 'sync_kind_settings'],
  ];

  const off = $derived(sync.phase === 'Off');
  let server = $state('');
  let typed = $state('');
  let wordsField = $state<HTMLTextAreaElement>();
  let scanning = $state(false);
  let noCamera = $state(false);
  /** A scanned code, until the user has seen its server and joins or not. */
  let scanned = $state.raw<QrPayload | null>(null);
  /** The code on show. */
  let words = $state<string | null>(null);
  let qr = $state.raw<QrMatrix | null>(null);
  let copied = $state(false);
  let deleting = $state(false);

  const offError = $derived(refused ?? sync.last_error);
  const failed = $derived(!sync.running && sync.last_error !== null);
  const status = $derived.by(() => {
    if (sync.running) return t('sync_running');
    if (sync.last_error !== null) return syncErrorText(sync.last_error);
    return sync.last_success_ms === null
      ? t('sync_never')
      : t('sync_last', agoText(sync.last_success_ms));
  });

  // A join that started needs the typed words no more, and the code on show goes with the chain.
  $effect(() => {
    if (off) hideCode();
    else {
      typed = '';
      noCamera = false;
    }
  });

  function hideCode(): void {
    words = null;
    qr = null;
    copied = false;
    deleting = false;
  }

  async function toggleCode(): Promise<void> {
    if (words !== null) {
      hideCode();
      return;
    }
    const code = await host.syncWords();
    if (!off) words = code;
  }

  async function toggleQr(): Promise<void> {
    if (qr !== null) {
      qr = null;
      return;
    }
    const matrix = await host.syncQr();
    if (words !== null) qr = matrix;
  }

  async function copy(code: string): Promise<void> {
    try {
      await navigator.clipboard.writeText(code);
      copied = true;
    } catch (error) {
      console.warn('notae: cannot copy the sync code:', error);
    }
  }

  /** Create or Join: what the card said of the camera gives way to how this goes. */
  function begin(message: ToWorker): void {
    noCamera = false;
    host.send(message);
  }

  function scan(): void {
    noCamera = false;
    scanning = true;
  }

  function codeScanned(payload: QrPayload): void {
    scanning = false;
    scanned = payload;
  }

  async function cameraDenied(): Promise<void> {
    scanning = false;
    noCamera = true;
    // The closing dialog gives the keyboard back to Scan QR code first.
    await tick();
    wordsField?.focus();
  }

  function joinScanned(payload: QrPayload): void {
    scanned = null;
    // Should the join fail, the address is there to try again with; the words are not.
    server = payload.server;
    begin({ type: 'syncJoin', server: payload.server, words: payload.words });
  }

  /** Turning one kind off keeps the others as they were shown: all on, while everything syncs. */
  function setKind(kind: keyof SyncKinds, on: boolean): void {
    const { everything, ...kinds } = sync.kinds;
    const others = everything
      ? (Object.fromEntries(KINDS.map(([name]) => [name, true])) as typeof kinds)
      : kinds;
    host.send({ type: 'syncSetKinds', kinds: { ...others, everything: false, [kind]: on } });
  }

  function deleteOnServer(): void {
    deleting = false;
    host.send({ type: 'syncDelete' });
  }
</script>

<section aria-labelledby="settings-sync">
  <h2 id="settings-sync">{t('settings_sync')}</h2>
  {#if off}
    <p class="muted">{t('sync_intro')}</p>
    <label class="labelled">
      <span>{t('sync_server')}</span>
      <input
        class="field"
        type="url"
        autocomplete="off"
        autocapitalize="none"
        spellcheck="false"
        aria-describedby="sync-server-hint"
        bind:value={server}
      />
    </label>
    <p id="sync-server-hint" class="muted small">{t('sync_server_hint')}</p>
    <div class="buttons">
      <button
        type="button"
        class="tonal"
        disabled={server.trim() === ''}
        onclick={() => begin({ type: 'syncCreate', server: server.trim() })}
      >
        {t('sync_create')}
      </button>
    </div>
    <!-- Not filled in again by the browser, nor sent to its spelling service: the words are a secret. -->
    <label class="labelled">
      <span>{t('sync_words')}</span>
      <textarea
        class="field"
        rows="3"
        autocomplete="off"
        autocapitalize="none"
        spellcheck="false"
        aria-describedby="sync-words-hint"
        bind:this={wordsField}
        bind:value={typed}></textarea>
    </label>
    <p id="sync-words-hint" class="muted small">{t('sync_words_hint')}</p>
    <div class="buttons">
      <button
        type="button"
        class="tonal"
        disabled={server.trim() === '' || typed.trim() === ''}
        onclick={() => begin({ type: 'syncJoin', server: server.trim(), words: typed.trim() })}
      >
        {t('sync_join')}
      </button>
      <button type="button" class="tonal" onclick={scan}>{t('sync_scan_qr')}</button>
    </div>
    {#if noCamera}
      <p class="error" role="alert">{t('sync_camera_denied')}</p>
    {:else if offError !== null}
      <p class="error" role="alert">{syncErrorText(offError)}</p>
    {/if}
  {:else}
    <p class="server">{sync.server ?? ''}</p>
    <p class={failed ? 'error' : 'muted'} role="status">{status}</p>
    <div class="buttons">
      <button
        type="button"
        class="tonal"
        disabled={sync.running}
        onclick={() => host.send({ type: 'syncNow' })}
      >
        {t('sync_now')}
      </button>
    </div>
    <div>
      <label class="line">
        <span class="grow">{t('sync_everything')}</span>
        <input
          type="checkbox"
          role="switch"
          checked={sync.kinds.everything}
          onchange={(event) =>
            host.send({
              type: 'syncSetKinds',
              kinds: { ...sync.kinds, everything: event.currentTarget.checked },
            })}
        />
      </label>
      {#each KINDS as [kind, label] (kind)}
        <label class="line">
          <span class="grow">{t(label)}</span>
          <input
            type="checkbox"
            role="switch"
            checked={sync.kinds.everything || sync.kinds[kind]}
            onchange={(event) => setKind(kind, event.currentTarget.checked)}
          />
        </label>
      {/each}
    </div>
    <div class="buttons">
      <button type="button" class="tonal" aria-expanded={words !== null} onclick={toggleCode}>
        {t('sync_show_code')}
      </button>
    </div>
    {#if words !== null}
      {@const code = words}
      <p class="code" translate="no">{code}</p>
      <p class="muted small">{t('sync_code_secret')}</p>
      <div class="buttons">
        <button type="button" class="tonal" onclick={() => copy(code)}>
          {t(copied ? 'sync_copied' : 'sync_copy')}
        </button>
        <button type="button" class="tonal" onclick={toggleQr}>
          {t(qr === null ? 'sync_show_qr' : 'sync_hide_qr')}
        </button>
      </div>
      {#if qr !== null}
        <QrCode matrix={qr} label={t('sync_show_code')} />
      {/if}
    {/if}
    <div class="buttons">
      <button type="button" class="tonal" onclick={() => host.send({ type: 'syncLeave' })}>
        {t('sync_turn_off')}
      </button>
      <button type="button" class="text" disabled={sync.running} onclick={() => (deleting = true)}>
        {t('sync_delete_server')}
      </button>
    </div>
    <p class="muted small">{t('sync_turn_off_hint')}</p>
  {/if}
</section>

<Modal open={scanning} title={t('sync_scan_title')} onClose={() => (scanning = false)} wide>
  <QrScan decode={host.decodeQr.bind(host)} onPayload={codeScanned} onDenied={cameraDenied} />
  <div class="actions">
    <button type="button" class="text" onclick={() => (scanning = false)}>{t('set_cancel')}</button>
  </div>
</Modal>

<Modal
  open={scanned !== null}
  title={t('sync_scan_confirm_title')}
  onClose={() => (scanned = null)}
>
  {#if scanned !== null}
    {@const payload = scanned}
    <p class="message lines">{t('sync_scan_confirm_body', payload.server)}</p>
    <div class="actions">
      <button type="button" class="text" onclick={() => (scanned = null)}>{t('set_cancel')}</button>
      <button type="button" class="primary" onclick={() => joinScanned(payload)}>
        {t('sync_join')}
      </button>
    </div>
  {/if}
</Modal>

<Modal open={deleting} title={t('sync_delete_title')} onClose={() => (deleting = false)}>
  <p class="message">{t('sync_delete_body')}</p>
  <div class="actions">
    <button type="button" class="text" onclick={() => (deleting = false)}>{t('set_cancel')}</button>
    <button type="button" class="primary" onclick={deleteOnServer}>
      {t('sync_delete_confirm')}
    </button>
  </div>
</Modal>

<style>
  /* As the other cards of Settings. */
  section {
    display: grid;
    gap: var(--space-s);
    padding: var(--space-m) var(--space-l);
    border-radius: var(--radius);
    background: var(--surface);
  }
  h2 {
    margin: 0;
    color: var(--accent);
    font-size: 1rem;
  }
  p {
    margin: 0;
  }
  .small {
    font-size: var(--text-s);
  }
  .buttons {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: var(--space-s);
  }
  .line {
    display: flex;
    align-items: center;
    gap: var(--space-m);
    min-height: 48px;
    cursor: pointer;
  }
  .grow {
    flex: 1;
    min-width: 0;
  }
  .server,
  .lines {
    overflow-wrap: anywhere;
  }
  .lines {
    white-space: pre-line;
  }
  textarea {
    resize: vertical;
  }
  .code {
    padding: var(--space-m);
    border-radius: var(--radius);
    background: var(--field);
    line-height: 1.5;
    user-select: all;
  }
  button:disabled {
    opacity: 0.5;
    cursor: default;
  }
</style>
