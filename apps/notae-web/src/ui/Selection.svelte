<script lang="ts">
  // Picking scores (T3, Selection.kt): in place of the large title, All and "N selected"; along the bottom of the list
  // the bar with Favorite (Unfavorite when every picked score is one already), Add to set (with a set to add to),
  // Share and Details (with exactly one). Each action ends the picking, as the app's Back does (Library's back()).
  // Select in the ⋮ starts it with none picked: "0 selected", and the actions wait for a pick.
  import { fade } from 'svelte/transition';
  import type { Action, Row, SetCard } from '../lib/core/types';
  import { setDetail } from '../lib/format';
  import { t, tp } from '../lib/i18n';
  import { duration, motion } from '../lib/motion';
  import Icon from './Icon.svelte';
  import Modal from './Modal.svelte';
  import Thumb from './Thumb.svelte';

  let {
    picked,
    rows,
    sets,
    send,
    onPicks,
    onEnd,
  }: {
    /** The picked scores, in the list's order. */
    picked: Row[];
    /** Every score the list shows, for All. */
    rows: Row[];
    sets: SetCard[];
    send: (action: Action) => void;
    /** Picks exactly these scores, by selection id; none ends a picking a pick started. */
    onPicks: (ids: string[]) => void;
    /** Ends the picking, after an action of the bar. */
    onEnd: () => void;
  } = $props();

  const none = $derived(picked.length === 0);
  const everything = $derived(!none && picked.length === rows.length);
  const allFavorite = $derived(!none && picked.every((row) => row.favorite));
  const noteKeys = $derived([...new Set(picked.map((row) => row.note_key))]);
  let addingToSet = $state(false);
  let bar = $state<HTMLElement>();

  // The bar slides up from the bottom edge (W4, Medium, emphasized); with less motion it is there at once.
  $effect(() => {
    const ms = duration(motion.medium);
    if (bar === undefined || ms === 0) return;
    bar.animate([{ transform: 'translateY(100%)' }, { transform: 'none' }], {
      duration: ms,
      easing: 'cubic-bezier(0.22, 0.25, 0, 1)',
    });
  });

  function done(action?: Action): void {
    onEnd();
    if (action !== undefined) send(action);
  }

  function favorite(): void {
    // Every picked score becomes a favorite; when all are already, they stop being ones.
    const keys = new Set(
      picked.filter((row) => allFavorite || !row.favorite).map((row) => row.note_key),
    );
    onEnd();
    for (const note_key of keys) send({ type: 'ToggleFavorite', note_key });
  }
</script>

<div class="head">
  <button
    type="button"
    class="all"
    role="checkbox"
    aria-checked={everything}
    onclick={() => onPicks(everything ? [] : rows.map((row) => row.selection_id))}
  >
    <span class="ring" class:on={everything} aria-hidden="true"></span>
    {t('selection_all')}
  </button>
  <h1 class="selection-count" aria-live="polite">
    {#key picked.length}
      <span in:fade={{ duration: duration(motion.short) }}>
        {tp('selection_count', picked.length, picked.length)}
      </span>
    {/key}
  </h1>
  <button type="button" class="icon cancel" aria-label={t('selection_cancel')} onclick={onEnd}>
    <Icon name="close" />
  </button>
</div>

<div
  class="bar"
  role="toolbar"
  aria-label={tp('selection_count', picked.length, picked.length)}
  bind:this={bar}
>
  <button type="button" disabled={none} onclick={favorite}>
    <Icon name={allFavorite ? 'star-filled' : 'star'} />
    {t(allFavorite ? 'selection_unfavorite' : 'selection_favorite')}
  </button>
  <button type="button" disabled={none || sets.length === 0} onclick={() => (addingToSet = true)}>
    <Icon name="sets" />{t('selection_add_to_set')}
  </button>
  <button
    type="button"
    disabled={none}
    onclick={() => done({ type: 'ShareScores', note_keys: noteKeys })}
  >
    <Icon name="share" />{t('selection_share')}
  </button>
  <button
    type="button"
    disabled={picked.length !== 1}
    onclick={() => {
      const [one] = picked;
      if (one !== undefined) done({ type: 'SelectScore', selection_id: one.selection_id });
    }}
  >
    <Icon name="info" />{t('selection_details')}
  </button>
</div>

<Modal open={addingToSet} title={t('score_add_to_set')} wide onClose={() => (addingToSet = false)}>
  <p class="muted">{tp('selection_count', picked.length, picked.length)}</p>
  <ul class="sets">
    {#each sets as set (set.id)}
      <li>
        <button
          type="button"
          class="set"
          onclick={() => {
            addingToSet = false;
            done({ type: 'AddScoresToSet', set_id: set.id, note_keys: noteKeys });
          }}
        >
          <span class="thumb" aria-hidden="true"><Thumb name={set.previews[0] ?? null} /></span>
          <span class="label">
            <span class="name">{set.name}</span>
            <span class="muted small">{setDetail(set.date, set.pieces, set.notes)}</span>
          </span>
        </button>
      </li>
    {/each}
  </ul>
  <div class="actions">
    <button type="button" class="text" onclick={() => (addingToSet = false)}>
      {t('set_cancel')}
    </button>
  </div>
</Modal>

<style>
  .head {
    display: flex;
    align-items: center;
    gap: var(--space-s);
    min-height: 56px;
    margin: var(--space-s) 0 0;
  }
  h1 {
    margin: 0;
    font-size: 1.625rem;
    font-weight: 650;
  }
  /* One UI's round All checkbox, its label under it. */
  .cancel {
    margin-inline-start: auto;
  }
  .all {
    display: grid;
    justify-items: center;
    gap: 2px;
    min-width: 52px;
    padding: 4px;
    border: none;
    border-radius: 12px;
    background: none;
    color: var(--text);
    font: inherit;
    font-size: 0.75rem;
    cursor: pointer;
  }
  .ring {
    box-sizing: border-box;
    width: 22px;
    height: 22px;
    border: 2px solid var(--text-muted);
    border-radius: 50%;
    transition: border var(--motion-short) var(--ease-standard);
  }
  .ring.on {
    border: 6px solid var(--accent);
  }
  /* The bar along the bottom of the list (T3): it takes the place of the bottom navigation in a narrow window, and
     spans the list's column beside the sidebar or rail and the details in a wide one (Library.svelte's --bar-*). */
  .bar {
    position: fixed;
    inset-inline: var(--bar-start, 0) var(--bar-end, 0);
    bottom: 0;
    z-index: 2;
    display: flex;
    justify-content: center;
    gap: var(--space-l);
    padding: var(--space-s) var(--space-m) calc(var(--space-s) + env(safe-area-inset-bottom));
    border-top: 1px solid var(--line);
    background: var(--bg);
  }
  .bar button {
    display: grid;
    justify-items: center;
    gap: 2px;
    min-width: 72px;
    padding: 6px var(--space-s);
    border: none;
    border-radius: 16px;
    background: none;
    color: var(--text);
    font: inherit;
    font-size: 0.75rem;
    font-weight: 500;
    cursor: pointer;
    transition: background-color var(--motion-short) var(--ease-standard);
  }
  .bar button:hover:not(:disabled),
  .bar button:active:not(:disabled) {
    background: var(--field);
  }
  .bar button:disabled {
    opacity: 0.38;
    cursor: default;
  }
  .sets {
    display: grid;
    max-height: 60dvh;
    margin: 0;
    padding: 0;
    overflow: auto;
    list-style: none;
  }
  .set {
    display: flex;
    align-items: center;
    gap: var(--space-m);
    width: 100%;
    min-height: 64px;
    padding: 0 var(--space-m);
    border: none;
    border-radius: 16px;
    background: none;
    color: var(--text);
    font: inherit;
    text-align: start;
    cursor: pointer;
  }
  .set:hover {
    background: var(--field);
  }
  .thumb {
    flex: none;
    width: 40px;
    aspect-ratio: 3 / 4;
    overflow: hidden;
    border-radius: var(--space-xs);
    background: var(--field);
  }
  .label {
    display: grid;
    min-width: 0;
  }
  .small {
    font-size: var(--text-s);
  }
  .name {
    overflow: hidden;
    font-weight: 600;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
</style>
