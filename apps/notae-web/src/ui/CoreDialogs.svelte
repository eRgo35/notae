<script lang="ts">
  // The dialogs the core keeps in the snapshot (SetOverlays.kt and the import confirmation in
  // SettingsScreen.kt): the set dialog, Delete set, Remove piece, Add to set, the add picker, the
  // details editor and the import confirmation. Each is open while the snapshot has it; Escape,
  // Back and Cancel send the core its Cancel.
  import type { Action, Snapshot } from '../lib/core/types';
  import { setDetail, statusText } from '../lib/format';
  import { t, tp } from '../lib/i18n';
  import AddPicker from './AddPicker.svelte';
  import Modal from './Modal.svelte';

  let { snapshot, send }: { snapshot: Snapshot; send: (action: Action) => void } = $props();

  const setDialog = $derived(snapshot.set_dialog);
  const deleteSet = $derived(snapshot.delete_set);
  const removeItem = $derived(snapshot.remove_item);
  const addToSet = $derived(snapshot.add_to_set);
  const editor = $derived(snapshot.metadata_editor);
  const confirmation = $derived(snapshot.import_confirmation);

  function saveSet(event: SubmitEvent): void {
    event.preventDefault();
    const form = new FormData(event.currentTarget as HTMLFormElement);
    const text = (name: string) => String(form.get(name) ?? '');
    const date = text('date');
    const notes = text('notes');
    send({
      type: 'SaveSetDialog',
      name: text('name'),
      date: date === '' ? null : date,
      notes: notes.trim() === '' ? null : notes,
    });
  }

  function saveMetadata(event: SubmitEvent, note_key: string): void {
    event.preventDefault();
    const form = new FormData(event.currentTarget as HTMLFormElement);
    const text = (name: string) => String(form.get(name) ?? '');
    send({
      type: 'SaveMetadata',
      note_key,
      number: text('number'),
      title: text('title'),
      composer: text('composer'),
      tags: text('tags'),
    });
  }
</script>

<Modal
  open={setDialog !== null}
  title={t(setDialog?.set_id == null ? 'library_new_set' : 'set_edit')}
  onClose={() => send({ type: 'CancelSetDialog' })}
>
  {#if setDialog !== null}
    <!-- Keyed: reopened for another set, the fields start from its values. -->
    {#key setDialog.set_id}
      <form class="form" onsubmit={saveSet}>
        <label class="labelled">
          <span>{t('set_name')}</span>
          <input
            class="field"
            name="name"
            value={setDialog.name}
            placeholder={t('set_name_hint')}
            aria-invalid={setDialog.error === 'EmptyName'}
            aria-describedby={setDialog.error === 'EmptyName' ? 'set-error' : undefined}
          />
        </label>
        {#if setDialog.error === 'EmptyName'}
          <p id="set-error" class="error" role="alert">{t('set_error_name')}</p>
        {/if}
        <label class="labelled">
          <span>{t('set_date')}</span>
          <input
            class="field"
            type="date"
            name="date"
            value={setDialog.date ?? ''}
            aria-invalid={setDialog.error === 'InvalidDate'}
            aria-describedby={setDialog.error === 'InvalidDate' ? 'set-error' : undefined}
          />
        </label>
        {#if setDialog.error === 'InvalidDate'}
          <p id="set-error" class="error" role="alert">{t('set_error_date')}</p>
        {/if}
        <label class="labelled">
          <span>{t('set_notes_label')}</span>
          <textarea
            class="field"
            name="notes"
            rows="3"
            placeholder={t('set_notes_hint')}
            value={setDialog.notes ?? ''}></textarea>
        </label>
        <div class="actions">
          <button type="button" class="text" onclick={() => send({ type: 'CancelSetDialog' })}>
            {t('set_cancel')}
          </button>
          <button type="submit" class="primary">{t('set_save')}</button>
        </div>
      </form>
    {/key}
  {/if}
</Modal>

<Modal
  open={deleteSet !== null}
  title={t('set_delete_title', deleteSet?.name ?? '')}
  onClose={() => send({ type: 'CancelDeleteSet' })}
>
  <p class="message">{t('set_delete_body')}</p>
  <div class="actions">
    <button type="button" class="text" onclick={() => send({ type: 'CancelDeleteSet' })}>
      {t('set_cancel')}
    </button>
    <button type="button" class="primary danger" onclick={() => send({ type: 'ConfirmDeleteSet' })}>
      {t('set_delete_confirm')}
    </button>
  </div>
</Modal>

<Modal
  open={removeItem !== null}
  title={t('set_remove_item_title', removeItem?.title ?? '')}
  onClose={() => send({ type: 'CancelRemoveSetItem' })}
>
  <p class="message">{t('set_remove_item_body')}</p>
  <div class="actions">
    <button type="button" class="text" onclick={() => send({ type: 'CancelRemoveSetItem' })}>
      {t('set_cancel')}
    </button>
    <button
      type="button"
      class="primary danger"
      onclick={() => send({ type: 'ConfirmRemoveSetItem' })}
    >
      {t('set_remove_item_confirm')}
    </button>
  </div>
</Modal>

<Modal
  open={addToSet !== null}
  title={t('selection_add_to_set')}
  onClose={() => send({ type: 'CloseAddToSet' })}
  wide
>
  {#if addToSet !== null}
    {@const note_key = addToSet.note_key}
    <p class="muted">{addToSet.title}</p>
    <ul class="choices">
      {#each addToSet.choices as choice (choice.id)}
        <li>
          <label>
            <input
              type="checkbox"
              checked={choice.checked}
              onchange={() => send({ type: 'ToggleSetMembership', set_id: choice.id, note_key })}
            />
            <span class="choice">
              <span>{choice.name}</span>
              <span class="muted small">{setDetail(choice.date, choice.pieces, choice.notes)}</span>
            </span>
          </label>
        </li>
      {/each}
    </ul>
    <div class="actions">
      <button type="button" class="text" onclick={() => send({ type: 'AddToSetNewSet' })}>
        {t('library_new_set')}
      </button>
      <button type="button" class="primary" onclick={() => send({ type: 'CloseAddToSet' })}>
        {t('picker_done')}
      </button>
    </div>
  {/if}
</Modal>

{#if snapshot.add_picker !== null}
  <AddPicker picker={snapshot.add_picker} {send} />
{/if}

<Modal
  open={editor !== null}
  title={t('score_edit_details')}
  onClose={() => send({ type: 'CancelMetadata' })}
>
  {#if editor !== null}
    {@const note_key = editor.note_key}
    {#key note_key}
      <form class="form" onsubmit={(event) => saveMetadata(event, note_key)}>
        <p class="muted">{t('metadata_intro')}</p>
        <label class="labelled">
          <span>{t('details_title')}</span>
          <input
            class="field"
            name="title"
            value={editor.title}
            placeholder={t('metadata_title_hint')}
          />
        </label>
        <label class="labelled">
          <span>{t('metadata_composer')}</span>
          <input
            class="field"
            name="composer"
            value={editor.composer}
            placeholder={t('metadata_composer_hint')}
          />
        </label>
        <label class="labelled">
          <span>{t('metadata_number')}</span>
          <input
            class="field"
            name="number"
            inputmode="numeric"
            value={editor.number}
            placeholder={t('metadata_number_hint')}
          />
        </label>
        <label class="labelled">
          <span>{t('details_tags')}</span>
          <input
            class="field"
            name="tags"
            value={editor.tags.join(', ')}
            placeholder={t('metadata_tags_hint')}
          />
        </label>
        {#if editor.error !== null}
          <p class="error" role="alert">
            {statusText({ type: 'Failed', failure: editor.error })}
          </p>
        {/if}
        <div class="actions">
          <button type="button" class="text" onclick={() => send({ type: 'CancelMetadata' })}>
            {t('metadata_cancel')}
          </button>
          <button type="submit" class="primary">{t('metadata_save')}</button>
        </div>
      </form>
    {/key}
  {/if}
</Modal>

<Modal
  open={confirmation !== null}
  title={confirmation?.shared != null
    ? t('shared_set_review_title', confirmation.shared.name)
    : tp('import_title', confirmation?.sets ?? 0)}
  onClose={() => send({ type: 'ImportCancelled' })}
>
  {#if confirmation !== null}
    {@const shared = confirmation.shared}
    {#if shared !== null}
      {@const total = shared.matched + shared.unmatched.length}
      <p class="muted">{tp('shared_set_matched', total, shared.matched, total)}</p>
      {#if confirmation.replaced[0] !== undefined}
        <p class="muted">{t('shared_set_exists', confirmation.replaced[0])}</p>
      {/if}
      {#if shared.unmatched.length > 0}
        <h3>{t('shared_set_unmatched')}</h3>
        <ul class="unmatched">
          {#each shared.unmatched as piece, i (i)}
            <li>
              {#if piece.number !== null}<span class="muted">{piece.number}</span>{/if}
              <span>{piece.title}</span>
            </li>
          {/each}
        </ul>
      {/if}
    {:else if confirmation.replaced.length > 0}
      <p class="muted">{t('import_replaced', confirmation.replaced.join(', '))}</p>
    {/if}
    <div class="actions">
      <button type="button" class="text" onclick={() => send({ type: 'ImportCancelled' })}>
        {t('set_cancel')}
      </button>
      {#if shared?.exists === true}
        <button type="button" class="text" onclick={() => send({ type: 'ImportConfirmed' })}>
          {t('replace')}
        </button>
        <button type="button" class="primary" onclick={() => send({ type: 'ImportKeepBoth' })}>
          {t('keep_both')}
        </button>
      {:else}
        <button type="button" class="primary" onclick={() => send({ type: 'ImportConfirmed' })}>
          {t('import_confirm')}
        </button>
      {/if}
    </div>
  {/if}
</Modal>

<style>
  .form {
    display: grid;
    gap: var(--space-m);
  }
  .form p {
    margin: 0;
  }
  p {
    margin: 0;
  }
  ul {
    margin: 0;
    padding: 0;
    list-style: none;
  }
  .choices {
    display: grid;
    max-height: 50dvh;
    overflow: auto;
  }
  .choices label {
    display: flex;
    align-items: center;
    gap: var(--space-m);
    min-height: 56px;
    cursor: pointer;
  }
  .choices input {
    width: 20px;
    height: 20px;
    accent-color: var(--accent);
  }
  .choice {
    display: grid;
  }
  .small {
    font-size: var(--text-s);
  }
  h3 {
    margin: var(--space-s) 0 0;
    font-size: 1rem;
  }
  .unmatched {
    display: grid;
    gap: var(--space-xs);
    max-height: 200px;
    overflow: auto;
  }
  .unmatched li {
    display: flex;
    gap: var(--space-m);
  }
</style>
