<script lang="ts">
  // A full-screen message when Notae cannot run in this tab, with at most one way out.
  let {
    message,
    action = null,
    onAction,
  }: { message: string; action?: string | null; onAction?: () => void } = $props();
</script>

<main class="screen">
  <p class="message">{message}</p>
  {#if action !== null}
    <button type="button" class="primary" onclick={onAction}>{action}</button>
  {/if}
</main>
