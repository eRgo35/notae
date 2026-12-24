<script lang="ts">
  // What the library is doing or has done: the phase text, Cancel or Dismiss, and while busy a bar
  // filled to the fraction, or moving when the total is unknown. Nothing without a message. It floats over the foot of
  // the screen, so nothing under it moves when it comes and goes: a click never lands on another score (#257).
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
  <section class="banner" class:busy={banner.busy}>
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
    position: fixed;
    inset-inline: 0;
    bottom: calc(var(--space-l) + env(safe-area-inset-bottom));
    z-index: 1;
    box-sizing: border-box;
    width: fit-content;
    max-width: min(32rem, 100% - 2 * var(--space-m));
    margin-inline: auto;
    animation: screen-fade-in var(--motion-medium) linear;
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: var(--space-s) var(--space-m);
    padding: var(--space-s) var(--space-s) var(--space-s) var(--space-m);
    border-radius: var(--radius);
    /* The line keeps its edge in dark, where a shadow does not show. */
    border: 1px solid var(--line);
    background: var(--surface);
    box-shadow: 0 4px 18px rgb(0 0 0 / 0.18);
  }
  /* The bar keeps its length while the count beside it grows. */
  .busy {
    width: 100%;
  }
  /* Above the selection's bar and the new version's message. */
  :global(body:has(.library.selecting, section.update)) .banner {
    bottom: calc(96px + env(safe-area-inset-bottom));
  }
  /* A narrow window: above the bottom bar too. */
  @media (max-width: 959.98px) {
    .banner {
      bottom: calc(88px + env(safe-area-inset-bottom));
    }
  }
  .message {
    flex: 0 1 auto;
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
