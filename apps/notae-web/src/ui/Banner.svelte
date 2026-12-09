<script lang="ts">
  // What the library is doing or has done: the phase text, Cancel or Dismiss, and while busy a bar
  // filled to the fraction, or moving when the total is unknown. Nothing without a message.
  import type { Action, Banner } from '../lib/core/types';
  import { statusText } from '../lib/format';
  import { t } from '../lib/i18n';

  let { banner, send }: { banner: Banner; send: (action: Action) => void } = $props();

  const text = $derived(banner.message === null ? '' : statusText(banner.message));
</script>

{#if banner.message !== null}
  <section class="banner">
    <p class="message" class:error={banner.failed} role={banner.failed ? 'alert' : 'status'}>
      {text}
    </p>
    <div class="actions">
      {#if banner.cancel_enabled}
        <button type="button" class="text" onclick={() => send({ type: 'CancelRescan' })}>
          {t('banner_cancel')}
        </button>
      {/if}
      {#if banner.acknowledge_enabled}
        <button type="button" class="text" onclick={() => send({ type: 'AcknowledgeOperation' })}>
          {t('banner_dismiss')}
        </button>
      {/if}
    </div>
    {#if banner.busy && banner.fraction !== null}
      <progress aria-label={text} value={banner.fraction}></progress>
    {:else if banner.busy}
      <progress aria-label={text}></progress>
    {/if}
  </section>
{/if}

<style>
  .banner {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: var(--space-s) var(--space-m);
    padding: var(--space-s) var(--space-s) var(--space-s) var(--space-m);
    border-radius: var(--radius);
    background: var(--surface);
  }
  .message {
    flex: 1 1 10rem;
    white-space: pre-line;
  }
  .actions {
    margin-inline-start: auto;
  }
  progress {
    flex: 1 0 100%;
    height: 4px;
    accent-color: var(--accent);
  }
</style>
