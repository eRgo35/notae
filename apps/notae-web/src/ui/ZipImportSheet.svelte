<script lang="ts">
  // Choosing a library ZIP: Setup's "Import scores from a ZIP", and the Library sheet (Task 9).
  // With a library open, the chosen file replaces it only once the user says so.
  import { t } from '../lib/i18n';

  let { libraryOpen, onImport }: { libraryOpen: boolean; onImport: (file: File) => void } =
    $props();

  let input: HTMLInputElement;
  let confirm: HTMLDialogElement;
  /** The file waiting for the user to confirm it replaces the library. */
  let chosen = $state<File | null>(null);

  function choose(): void {
    input.value = '';
    input.click();
  }

  function picked(): void {
    const file = input.files?.[0];
    if (file === undefined) return;
    if (!libraryOpen) {
      onImport(file);
      return;
    }
    chosen = file;
    confirm.showModal();
  }

  function replace(): void {
    const file = chosen;
    confirm.close();
    if (file !== null) onImport(file);
  }

  function chooseAnother(): void {
    confirm.close();
    choose();
  }
</script>

<section class="zip">
  <h2>{t('zip_import')}</h2>
  <input bind:this={input} type="file" accept=".zip,application/zip" hidden onchange={picked} />
  <button type="button" class="primary" onclick={choose}>{t('zip_choose')}</button>
</section>

<dialog bind:this={confirm} onclose={() => (chosen = null)}>
  <h2>{t('zip_replace_question', chosen?.name ?? '')}</h2>
  <p class="message">{t('zip_replace_detail')}</p>
  <div class="actions">
    <button type="button" class="text" onclick={chooseAnother}>{t('zip_choose_another')}</button>
    <button type="button" class="primary" onclick={replace}>{t('zip_replace')}</button>
  </div>
</dialog>

<style>
  .zip {
    display: grid;
    gap: var(--space-m);
  }
  .zip h2 {
    margin: 0;
    font-size: var(--text-m);
  }
</style>
