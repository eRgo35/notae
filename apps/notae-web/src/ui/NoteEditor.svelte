<script lang="ts">
  // A note's editor: a score note, a set note on a piece, or a text note in a set. Saving blank
  // text clears a score or set note; the core ignores a blank text note.
  import { untrack } from 'svelte';
  import { t } from '../lib/i18n';
  import Modal from './Modal.svelte';

  let {
    title,
    text,
    onSave,
    onClose,
    sheet = false,
  }: {
    title: string;
    text: string;
    onSave: (text: string) => void;
    onClose: () => void;
    /** Shown as a bottom sheet (a note on a bar) rather than a dialog. */
    sheet?: boolean;
  } = $props();

  let value = $state(untrack(() => text));
  let field = $state<HTMLTextAreaElement>();

  $effect(() => field?.focus());

  function save(event: SubmitEvent): void {
    event.preventDefault();
    onSave(value);
  }
</script>

<Modal open {title} {onClose} {sheet}>
  <form onsubmit={save}>
    <label class="labelled">
      <span>{t('note_field')}</span>
      <textarea class="field" bind:this={field} bind:value rows="5"></textarea>
    </label>
    <div class="actions">
      <button type="button" class="text" onclick={onClose}>{t('set_cancel')}</button>
      <button type="submit" class="primary">{t('note_save')}</button>
    </div>
  </form>
</Modal>

<style>
  form {
    display: grid;
    gap: var(--space-m);
  }
  textarea {
    resize: vertical;
  }
</style>
