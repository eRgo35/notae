<script lang="ts">
  // The Sets section (SetsPane.kt): the sort chip (Last edited, Name or Date), then one card per set in that order,
  // with its first pages, name, date and count and when it was edited. A card opens its set; its More button offers
  // Edit set, Share and Delete set. A new order glides the cards to their places (W4). Relaxed (#190) draws each set
  // as a big card with the whole first pages of its first three pieces, numbered in set order.
  import type { Action, LibraryView, SetCard, SetsSort } from '../lib/core/types';
  import { editedText, setDetail } from '../lib/format';
  import { t } from '../lib/i18n';
  import { glide } from '../lib/motion';
  import type { StringKey } from '../lib/strings.gen';
  import Icon from './Icon.svelte';
  import Modal from './Modal.svelte';
  import ShareSetDialog from './ShareSetDialog.svelte';
  import Thumb from './Thumb.svelte';

  let {
    cards,
    sort,
    view = 'Grid',
    send,
  }: {
    cards: SetCard[];
    sort: SetsSort;
    view?: LibraryView;
    send: (action: Action) => void;
  } = $props();
  const relaxed = $derived(view === 'Relaxed');

  const SORTS: [SetsSort, StringKey][] = [
    ['Edited', 'sets_sort_edited'],
    ['Name', 'sets_sort_name'],
    ['Date', 'sets_sort_date'],
  ];
  const sortName = $derived(
    t(SORTS.find(([choice]) => choice === sort)?.[1] ?? 'sets_sort_edited'),
  );
  let sorting = $state<HTMLDialogElement>();

  /** A card glides from its old place when the order changes (W4, Medium). */
  function reorder(node: Element, { from }: { from: DOMRect; to: DOMRect }) {
    glide(new Map([[node, from]]));
    return { duration: 0 };
  }

  /** The set whose actions are open, and whether its share choice is. */
  let acting = $state<SetCard | null>(null);
  let sharing = $state<SetCard | null>(null);

  function act(action: Action): void {
    acting = null;
    send(action);
  }
</script>

<div class="filters">
  <button
    type="button"
    class="chip"
    aria-label={t('sort_by_choice', sortName)}
    onclick={() => sorting?.showModal()}
  >
    <Icon name="reorder" />{sortName}<Icon name="down" />
  </button>
</div>

<div class="sets">
  <ul class="cards" class:relaxed>
    {#each cards as card (card.id)}
      <li class="card" animate:reorder>
        <button
          type="button"
          class="open"
          onclick={() => send({ type: 'OpenSet', set_id: card.id })}
        >
          <span class="previews" aria-hidden="true">
            {#each card.previews.slice(0, 3) as preview, i (i)}
              <span class="thumb">
                <Thumb name={preview} />{#if relaxed}<span class="page-number">{i + 1}</span>{/if}
              </span>
            {:else}
              <span class="thumb empty"><Icon name="sets" /></span>
            {/each}
          </span>
          <span class="name">{card.name}</span>
          <span class="muted small">{setDetail(card.date, card.count)}</span>
          <span class="muted small">{editedText(card.edited)}</span>
        </button>
        <button
          type="button"
          class="icon more"
          aria-label={t('score_more_actions', card.name)}
          onclick={() => (acting = card)}
        >
          <Icon name="more" />
        </button>
      </li>
    {/each}
  </ul>
</div>

<Modal open={acting !== null} title={acting?.name ?? ''} onClose={() => (acting = null)}>
  {#if acting !== null}
    {@const card = acting}
    <div class="sheet">
      <button type="button" class="tonal" onclick={() => act({ type: 'EditSet', set_id: card.id })}>
        <Icon name="edit" />{t('set_edit')}
      </button>
      <button
        type="button"
        class="tonal"
        onclick={() => {
          acting = null;
          sharing = card;
        }}
      >
        <Icon name="share" />{t('share_set')}
      </button>
      <button
        type="button"
        class="tonal"
        onclick={() => act({ type: 'DeleteSet', set_id: card.id })}
      >
        <Icon name="delete" />{t('set_delete')}
      </button>
    </div>
    <div class="actions">
      <button type="button" class="text" onclick={() => (acting = null)}>{t('set_cancel')}</button>
    </div>
  {/if}
</Modal>

<dialog bind:this={sorting} aria-labelledby="sets-sort-title">
  <h2 id="sets-sort-title">{t('sort_by')}</h2>
  <div class="choices" role="radiogroup" aria-labelledby="sets-sort-title">
    {#each SORTS as [choice, name] (choice)}
      <label>
        <input
          type="radio"
          name="sets-sort"
          checked={choice === sort}
          onchange={() => {
            sorting?.close();
            send({ type: 'SetSetsSort', sort: choice });
          }}
        />
        <span>{t(name)}</span>
      </label>
    {/each}
  </div>
  <div class="actions">
    <button type="button" class="text" onclick={() => sorting?.close()}>{t('dismiss')}</button>
  </div>
</dialog>

{#if sharing !== null}
  <ShareSetDialog
    setId={sharing.id}
    hasDrawings={sharing.has_drawings}
    {send}
    onClose={() => (sharing = null)}
  />
{/if}

<style>
  .filters {
    display: flex;
    gap: var(--space-s);
  }
  .chip :global(svg) {
    width: 16px;
    height: 16px;
  }
  .choices {
    display: grid;
  }
  label {
    display: flex;
    align-items: center;
    gap: var(--space-m);
    min-height: 48px;
    cursor: pointer;
  }
  .cards {
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(13rem, 1fr));
    gap: var(--space-m);
    margin: 0;
    padding: 0;
    list-style: none;
  }
  .card {
    position: relative;
    border-radius: var(--radius);
    background: var(--surface);
  }
  .open {
    box-sizing: border-box;
    display: grid;
    gap: var(--space-xs);
    width: 100%;
    padding: var(--space-m);
    border: none;
    border-radius: var(--radius);
    background: none;
    color: var(--text);
    font: inherit;
    text-align: start;
    cursor: pointer;
  }
  .previews {
    display: flex;
    gap: var(--space-xs);
    margin-bottom: var(--space-s);
  }
  .thumb {
    width: 48px;
    aspect-ratio: 3 / 4;
    overflow: hidden;
    border-radius: var(--space-xs);
    background: var(--field);
  }
  .thumb.empty {
    display: grid;
    place-items: center;
    color: var(--text-muted);
  }
  .name {
    padding-inline-end: 48px;
    font-weight: 600;
    overflow-wrap: anywhere;
  }
  .small {
    font-size: var(--text-s);
  }
  .more {
    position: absolute;
    top: var(--space-s);
    inset-inline-end: var(--space-s);
  }
  /* Relaxed (#190): one column where the list is narrow (a phone), two beside the menu, more where cards of 360 px
     fit more than twice; each card's three pages sit whole on accent-soft (SetsPane.kt RelaxedSetCard). */
  .sets {
    container-type: inline-size;
  }
  .cards.relaxed {
    grid-template-columns: repeat(
      auto-fill,
      minmax(min(360px, calc((100% - var(--space-m)) / 2)), 1fr)
    );
  }
  @container (width < 480px) {
    .cards.relaxed {
      grid-template-columns: minmax(0, 1fr);
    }
  }
  .relaxed .card {
    border-radius: 20px;
  }
  .relaxed .open {
    padding: 6px 6px var(--space-m);
  }
  .relaxed .previews {
    justify-content: center;
    gap: 10px;
    padding: 14px 12px;
    border-radius: 18px;
    background: var(--accent-soft);
  }
  .relaxed .thumb {
    position: relative;
    /* A third of the strip, at most 120 px, so every card's pages are one size. */
    flex: 0 0 min(120px, calc((100% - 20px) / 3));
    width: auto;
    min-width: 0;
    aspect-ratio: 1 / 1.41;
    background: var(--paper);
    box-shadow: inset 0 0 0 1px var(--line);
  }
  .relaxed .thumb :global(img) {
    object-fit: contain;
  }
  /* An empty set's page stays blank, as in Normal. */
  .relaxed .thumb.empty {
    background: var(--field);
  }
  .page-number {
    position: absolute;
    top: 6px;
    inset-inline-start: 6px;
    display: grid;
    place-items: center;
    min-width: 20px;
    height: 20px;
    border-radius: 10px;
    background: var(--accent);
    color: var(--on-accent);
    font-size: 11px;
    font-weight: 700;
  }
  .relaxed .more {
    top: auto;
    bottom: var(--space-s);
  }
  .sheet {
    display: grid;
    gap: var(--space-s);
  }
</style>
