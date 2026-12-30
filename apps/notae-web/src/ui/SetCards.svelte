<script lang="ts">
  // The Sets section (SetsPane.kt): one card per set in the order chosen in the ⋮ (LibraryMenu.svelte, #207),
  // with its first pages, name, date and count and when it was edited. A card opens its set; its More button offers
  // Edit set, Share and Delete set: a menu dropping down at it in a window 600 px wide or more, a sheet in a phone's. A new order glides the cards to their places (W4). Relaxed (#190) draws each set
  // as a big card with the whole first pages of its first three pieces, in set order.
  import type { Action, LibraryView, SetCard } from '../lib/core/types';
  import { editedText, setDetail } from '../lib/format';
  import { t } from '../lib/i18n';
  import { tileDrag, type TileDrag } from '../lib/tileDrag.svelte';
  import { MediaQuery } from 'svelte/reactivity';
  import Dropdown from './Dropdown.svelte';
  import Icon from './Icon.svelte';
  import Modal from './Modal.svelte';
  import ShareSetDialog from './ShareSetDialog.svelte';
  import Thumb from './Thumb.svelte';

  let {
    cards,
    view = 'Grid',
    archiveCollapsed = false,
    send,
  }: {
    cards: SetCard[];
    view?: LibraryView;
    archiveCollapsed?: boolean;
    send: (action: Action) => void;
  } = $props();
  const relaxed = $derived(view === 'Relaxed');

  /** The archived sets stand under their own heading, which folds them away; a card moves only among its own. */
  const current = $derived(cards.filter((card) => !card.archived));
  const archived = $derived(cards.filter((card) => card.archived));

  const dragOf = (group: () => SetCard[]) =>
    tileDrag({
      ids: () => group().map((card) => card.id),
      canMove: () => true,
      drop: (set_id, index) => send({ type: 'MoveSetTo', set_id, index }),
      step: (set_id, delta) => send({ type: 'MoveSet', set_id, delta }),
    });
  const currentTiles = dragOf(() => current);
  const archivedTiles = dragOf(() => archived);

  /** The app's Back during a drag ends it, the card back in its place: true says it did. */
  export function back(): boolean {
    return currentTiles.back() || archivedTiles.back();
  }

  const archive = (card: SetCard): Action => ({
    type: 'ArchiveSet',
    set_id: card.id,
    archived: !card.archived,
  });

  /** The set whose actions are open, and whether its share choice is. */
  let acting = $state<SetCard | null>(null);
  let sharing = $state<SetCard | null>(null);

  /** A window 600 px wide or more drops the set's menu down at its ⋮; a phone's has the sheet (Dropdown.svelte). */
  const wide = new MediaQuery('(min-width: 600px)');

  function act(action: Action): void {
    acting = null;
    send(action);
  }
</script>

{#snippet list(group: SetCard[], tiles: TileDrag)}
  {@const reorder = tiles.reorder}
  <ul class="cards" class:relaxed {@attach tiles.list}>
    {#each group as card, i (card.id)}
      <li
        class="card tile"
        animate:reorder
        class:dragged={tiles.dragged(i)}
        class:room={tiles.moving}
        class:settling={tiles.settling(i)}
        style:transform={tiles.shift(i)}
      >
        <button
          type="button"
          class="open"
          onclick={() => send({ type: 'OpenSet', set_id: card.id })}
        >
          <span class="previews" aria-hidden="true">
            {#each card.previews.slice(0, 3) as preview, i (i)}
              <span class="thumb">
                <Thumb name={preview} />
              </span>
            {:else}
              <span class="thumb empty"><Icon name="sets" /></span>
            {/each}
          </span>
          <span class="name">{card.name}</span>
          <span class="muted small">{setDetail(card.date, card.pieces, card.notes)}</span>
          <span class="muted small">{editedText(card.edited)}</span>
        </button>
        <span class="more">
          {#if wide.current}
            <Dropdown
              label={t('score_more_actions', card.name)}
              entries={[
                { name: t('set_edit'), run: () => send({ type: 'EditSet', set_id: card.id }) },
                { name: t('share_set'), run: () => (sharing = card) },
                {
                  name: t(card.archived ? 'set_unarchive' : 'set_archive'),
                  run: () => send(archive(card)),
                },
                { name: t('set_delete'), run: () => send({ type: 'DeleteSet', set_id: card.id }) },
              ]}
              buttonClass="icon"
              buttonLabel={t('score_more_actions', card.name)}
            >
              <Icon name="more" />
            </Dropdown>
          {:else}
            <button
              type="button"
              class="icon"
              aria-label={t('score_more_actions', card.name)}
              onclick={() => (acting = card)}
            >
              <Icon name="more" />
            </button>
          {/if}
        </span>
        {#if i > 0}
          <button
            type="button"
            class="sr"
            tabindex="-1"
            aria-label={t('set_move_up', card.name)}
            onclick={() => tiles.step(i, -1)}
          ></button>
        {/if}
        {#if i < group.length - 1}
          <button
            type="button"
            class="sr"
            tabindex="-1"
            aria-label={t('set_move_down', card.name)}
            onclick={() => tiles.step(i, 1)}
          ></button>
        {/if}
      </li>
    {/each}
  </ul>
{/snippet}

<div class="sets">
  {@render list(current, currentTiles)}
  {#if archived.length > 0}
    <h2>
      <button
        type="button"
        class="archive"
        aria-expanded={!archiveCollapsed}
        onclick={() => send({ type: 'SetSetsArchiveCollapsed', collapsed: !archiveCollapsed })}
      >
        {t('sets_archive')}
        <span class="count">{archived.length}</span>
        <span class="chevron" class:folded={archiveCollapsed}><Icon name="down" /></span>
      </button>
    </h2>
    {#if !archiveCollapsed}{@render list(archived, archivedTiles)}{/if}
  {/if}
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
      <button type="button" class="tonal" onclick={() => act(archive(card))}>
        <Icon name="archive" />{t(card.archived ? 'set_unarchive' : 'set_archive')}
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

{#if sharing !== null}
  <ShareSetDialog
    setId={sharing.id}
    hasDrawings={sharing.has_drawings}
    {send}
    onClose={() => (sharing = null)}
  />
{/if}

<style>
  h2 {
    margin: var(--space-m) 0 var(--space-s);
    font-size: var(--text-m);
  }
  .archive {
    display: flex;
    align-items: center;
    gap: var(--space-s);
    width: 100%;
    min-height: 48px;
    padding: 0 var(--space-xs);
    border: none;
    border-radius: 12px;
    background: none;
    color: var(--accent);
    font: inherit;
    font-weight: 600;
    text-align: start;
    cursor: pointer;
  }
  .archive .count {
    flex: 1;
    color: var(--text-muted);
    font-size: var(--text-s);
    font-weight: 400;
  }
  .chevron {
    color: var(--text-muted);
    transition: rotate var(--motion-short) var(--ease-emphasized);
  }
  .chevron.folded {
    rotate: -90deg;
  }
  :global([dir='rtl']) .chevron.folded {
    rotate: 90deg;
  }
  @media (prefers-reduced-motion: reduce) {
    .chevron {
      transition: none;
    }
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
  .relaxed .more {
    top: auto;
    bottom: var(--space-s);
  }
  .sheet {
    display: grid;
    gap: var(--space-s);
  }
</style>
