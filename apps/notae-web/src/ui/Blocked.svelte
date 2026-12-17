<script lang="ts">
  // A full-screen message when Notae cannot run in this tab, with at most one way out, in the middle of the window.
  // With a title (Notæ open in another tab, #214) it comes under the app's icon, and the message says why.
  let {
    title = null,
    message,
    action = null,
    onAction,
  }: {
    title?: string | null;
    message: string;
    action?: string | null;
    onAction?: () => void;
  } = $props();
  /** The way out is taken once: a double tap must not run it twice. */
  let acted = $state(false);
</script>

<main class="screen">
  {#if title !== null}
    <img src="/icons/icon-512.png" alt="" width="72" height="72" />
    <h1>{title}</h1>
  {/if}
  <p class="message">{message}</p>
  {#if action !== null}
    <button
      type="button"
      class="primary"
      disabled={acted}
      onclick={() => {
        if (acted) return;
        acted = true;
        onAction?.();
      }}
    >
      {action}
    </button>
  {/if}
</main>

<style>
  img {
    border-radius: 16px;
  }
</style>
