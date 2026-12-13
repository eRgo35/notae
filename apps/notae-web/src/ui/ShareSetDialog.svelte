<script lang="ts">
  // Share on a set (SetsPane.kt `ShareSetMenu`): Share set or Share set with notes, and Include
  // drawings when the set has any.
  import type { Action } from '../lib/core/types';
  import { t } from '../lib/i18n';
  import Icon from './Icon.svelte';
  import Modal from './Modal.svelte';

  let {
    setId,
    hasDrawings,
    send,
    onClose,
  }: {
    setId: string;
    hasDrawings: boolean;
    send: (action: Action) => void;
    onClose: () => void;
  } = $props();

  let drawings = $state(true);

  function share(with_notes: boolean): void {
    onClose();
    send({
      type: 'ShareSet',
      set_id: setId,
      with_notes,
      with_drawings: hasDrawings && drawings,
    });
  }
</script>

<Modal open title={t('share_set')} {onClose}>
  <div class="choices">
    <button type="button" class="tonal" onclick={() => share(false)}>
      <Icon name="share" />{t('share_set_plain')}
    </button>
    <button type="button" class="tonal" onclick={() => share(true)}>
      <Icon name="note" />{t('share_set_with_notes')}
    </button>
    {#if hasDrawings}
      <label class="switch">
        <span>{t('share_include_drawings')}</span>
        <input type="checkbox" role="switch" bind:checked={drawings} />
      </label>
    {/if}
  </div>
  <div class="actions">
    <button type="button" class="text" onclick={onClose}>{t('set_cancel')}</button>
  </div>
</Modal>

<style>
  .choices {
    display: grid;
    gap: var(--space-s);
  }
  .switch {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: var(--space-m);
    min-height: 48px;
    cursor: pointer;
  }
</style>
