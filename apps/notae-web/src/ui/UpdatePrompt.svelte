<script lang="ts">
  // Registers the service worker, and when a new version of Notae is waiting, says so with a way to
  // switch to it. Never reloads by itself: a reload would drop what the user is doing.
  import { registerSW } from 'virtual:pwa-register';
  import { t } from '../lib/i18n';

  let ready = $state(false);

  const updateSW = registerSW({
    onNeedRefresh() {
      ready = true;
    },
  });
</script>

{#if ready}
  <section class="update" role="status">
    <p class="message">{t('web_update_ready')}</p>
    <button type="button" class="text" onclick={() => updateSW(true)}>{t('web_reload')}</button>
  </section>
{/if}

<style>
  .update {
    position: fixed;
    inset-inline: var(--space-m);
    bottom: var(--space-m);
    max-width: 32rem;
    margin: 0 auto;
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: var(--space-s) var(--space-m);
    padding: var(--space-s) var(--space-s) var(--space-s) var(--space-m);
    border-radius: var(--radius);
    background: var(--surface);
    box-shadow: var(--page-shadow);
  }
  .message {
    flex: 1 1 10rem;
  }
</style>
