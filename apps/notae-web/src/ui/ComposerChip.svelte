<script lang="ts">
  // The composer filter on All scores, a composer's scores, Recent and Favorites (PhoneChrome.kt
  // `ComposerChip` and `ComposerSheet`): a chip with the composer shown, which opens the view's
  // composers as a radio list, All composers first, each with its count: dropping down from the chip
  // (Dropdown.svelte, #214), on a phone in a bottom sheet, as the Android phone's.
  import type { Action, Snapshot } from '../lib/core/types';
  import { t } from '../lib/i18n';
  import Dropdown from './Dropdown.svelte';
  import Icon from './Icon.svelte';

  let { snapshot, send }: { snapshot: Snapshot; send: (action: Action) => void } = $props();

  const current = $derived(
    snapshot.filter_composers.find((composer) => composer.name === snapshot.composer_filter) ??
      null,
  );
  const name = $derived(current?.name ?? t('all_composers'));

  function choose(composer: string | null): void {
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
  sheet
>
  <Icon name="person" />
  {name}
</Dropdown>
