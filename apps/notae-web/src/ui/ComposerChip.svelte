<script lang="ts">
  // The composer filter on All scores, a composer's scores, Recent and Favorites (PhoneChrome.kt
  // `ComposerChip` and `ComposerSheet`): a chip with the composer shown, which opens the view's
  // composers as a radio list, All composers first, each with its count: dropping down from the chip
  // (Dropdown.svelte, #214), on a phone in a dialog, as the Android phone keeps its sheet.
  import { closeDialog } from '../lib/motion';
  import type { Action, Snapshot } from '../lib/core/types';
  import { t } from '../lib/i18n';
  import Dropdown from './Dropdown.svelte';
  import Icon from './Icon.svelte';

  let { snapshot, send }: { snapshot: Snapshot; send: (action: Action) => void } = $props();

  let dialog = $state<HTMLDialogElement>();
  const current = $derived(
    snapshot.filter_composers.find((composer) => composer.name === snapshot.composer_filter) ??
      null,
  );
  const name = $derived(current?.name ?? t('all_composers'));

  function choose(composer: string | null): void {
    if (dialog?.open === true) closeDialog(dialog);
    send({ type: 'SelectComposerFilter', name: composer });
  }
</script>

<Dropdown
  label={t('library_composers')}
  entries={[
    { name: t('all_composers'), checked: current === null, run: () => choose(null) },
    ...snapshot.filter_composers.map((composer) => ({
      name: composer.name,
      count: composer.count,
      checked: current?.key === composer.key,
      run: () => choose(composer.name),
    })),
  ]}
  buttonClass="chip"
  buttonLabel={t('choose_composer', name)}
  pressed={current !== null}
  compact={() => dialog?.showModal()}
>
  <Icon name="person" />
  {name}
</Dropdown>

<dialog
  bind:this={dialog}
  oncancel={(event) => {
    event.preventDefault();
    if (dialog !== undefined) closeDialog(dialog);
  }}
  aria-labelledby="composer-title"
>
  <h2 id="composer-title">{t('library_composers')}</h2>
  <div class="choices" role="radiogroup" aria-labelledby="composer-title">
    <label>
      <input
        type="radio"
        name="composer"
        checked={current === null}
        onchange={() => choose(null)}
      />
      <span>{t('all_composers')}</span>
    </label>
    {#each snapshot.filter_composers as composer (composer.key)}
      <label>
        <input
          type="radio"
          name="composer"
          checked={current?.key === composer.key}
          onchange={() => choose(composer.name)}
        />
        <span>{composer.name}</span>
        <span class="count">{composer.count}</span>
      </label>
    {/each}
  </div>
  <div class="actions">
    <button type="button" class="text" onclick={() => dialog !== undefined && closeDialog(dialog)}>
      {t('dismiss')}
    </button>
  </div>
</dialog>

<style>
  .choices {
    display: grid;
    max-height: 60dvh;
    overflow: auto;
  }
  label {
    display: flex;
    align-items: center;
    gap: var(--space-m);
    min-height: 48px;
    cursor: pointer;
  }
  label span:first-of-type {
    flex: 1;
  }
  .count {
    color: var(--text-muted);
    font-size: var(--text-s);
  }
</style>
