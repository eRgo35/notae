<script lang="ts">
  // The open-source licenses, from Settings' About card: back and the title, then the notices
  // written at build time by scripts/third-party-licenses.mjs, one paragraph per block.
  import { onMount } from 'svelte';
  import type { Action } from '../lib/core/types';
  import { t } from '../lib/i18n';
  import Icon from './Icon.svelte';

  let { send }: { send: (action: Action) => void } = $props();

  let blocks = $state<string[]>([]);
  let region = $state<HTMLElement | null>(null);

  onMount(async () => {
    try {
      const response = await fetch('/third-party-licenses.txt');
      if (!response.ok) throw new Error(String(response.status));
      const text = await response.text();
      blocks = text.split(/\n{2,}/).filter((block) => block.trim() !== '');
    } catch {
      blocks = [];
    }
  });

  // The keyboard goes to the screen when it opens.
  $effect(() => region?.focus());
</script>

<main class="licenses" tabindex="-1" bind:this={region}>
  <header class="bar">
    <button
      type="button"
      class="icon"
      aria-label={t('licenses_back')}
      onclick={() => send({ type: 'CloseLicenses' })}
    >
      <Icon name="back" />
    </button>
    <h1>{t('settings_licenses')}</h1>
  </header>
  {#each blocks as block, index (index)}
    <pre>{block}</pre>
  {/each}
</main>

<style>
  .licenses {
    box-sizing: border-box;
    display: grid;
    gap: var(--space-m);
    max-width: 45rem;
    min-height: 100dvh;
    margin: 0 auto;
    padding: var(--space-s) var(--space-m) var(--space-l);
  }
  h1 {
    margin: 0;
    font-size: var(--text-l);
  }
  pre {
    margin: 0;
    white-space: pre-wrap;
    overflow-wrap: anywhere;
    font-size: var(--text-s);
  }
</style>
