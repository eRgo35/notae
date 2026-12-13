<script lang="ts">
  // A modal dialog with a heading, shown while [open]: Escape, the browser's Back and every Cancel
  // close it through [onClose]. The dialogs the core keeps (the set dialog, the confirmations, the
  // add picker…) are open while the snapshot has them; the others while their owner says so.
  import type { Snippet } from 'svelte';

  let {
    open,
    title,
    onClose,
    children,
    wide = false,
  }: {
    open: boolean;
    title: string;
    onClose: () => void;
    children: Snippet;
    /** A list to choose from, which takes more room than a question. */
    wide?: boolean;
  } = $props();

  let dialog = $state<HTMLDialogElement>();
  const id = `modal-${Math.random().toString(36).slice(2)}`;

  $effect(() => {
    if (dialog === undefined) return;
    if (open && !dialog.open) dialog.showModal();
    if (!open && dialog.open) dialog.close();
  });
</script>

<dialog
  bind:this={dialog}
  class:wide
  aria-labelledby={id}
  oncancel={(event) => {
    // The owner closes it, so a dialog the core keeps stays until the core lets it go.
    event.preventDefault();
    onClose();
  }}
>
  {#if open}
    <h2 {id}>{title}</h2>
    {@render children()}
  {/if}
</dialog>

<style>
  dialog.wide {
    width: min(36rem, calc(100vw - 2 * var(--space-m)));
    max-width: none;
  }
</style>
