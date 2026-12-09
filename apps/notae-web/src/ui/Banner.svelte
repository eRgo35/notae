<script lang="ts">
  // What the library is doing or has done: the phase text, Cancel or Dismiss, and while busy a bar
  // filled to the fraction, or moving when the total is unknown. Nothing without a message.
  import type { Action, Banner, Failure } from '../lib/core/types';
  import { statusText } from '../lib/format';
  import { t } from '../lib/i18n';

  let { banner, send }: { banner: Banner; send: (action: Action) => void } = $props();

  const text = $derived(banner.message === null ? '' : statusText(banner.message));
  const retry = $derived(banner.message?.type === 'Failed' && retried(banner.message.failure));

  /** A scan or database hiccup is retried by a new scan (OperationBanner.kt `failureStep`). */
  function retried(failure: Failure): boolean {
    switch (failure.type) {
      case 'EnumerationFailed':
      case 'CancellationStateClosed':
        return true;
      case 'IndexQuery':
      case 'IndexUpdate':
        return failure.index.type === 'Database';
      default:
        return false;
    }
  }

  function tryAgain(): void {
    // The new scan starts only once the failure is dismissed.
    send({ type: 'AcknowledgeOperation' });
    send({ type: 'Rescan' });
  }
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
      {#if banner.acknowledge_enabled && retry}
        <button type="button" class="text" onclick={tryAgain}>{t('banner_try_again')}</button>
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
