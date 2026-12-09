<script lang="ts">
  // A full-screen message when Notae cannot run in this tab, with at most one way out.
  let {
    message,
    action = null,
    onAction,
  }: { message: string; action?: string | null; onAction?: () => void } = $props();
  /** The way out is taken once: a double tap must not run it twice. */
  let acted = $state(false);
</script>

<main class="screen">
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
