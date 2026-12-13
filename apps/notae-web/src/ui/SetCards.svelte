<script lang="ts">
  // The Sets section (SetsPane.kt): New set, then one card per set, recently edited first, with its
  // first pages, name, date and count and when it was edited. A card opens its set; its More
  // button offers Edit set, Share and Delete set.
  import type { Action, SetCard } from '../lib/core/types';
  import { editedText, setDetail } from '../lib/format';
  import { t } from '../lib/i18n';
  import Icon from './Icon.svelte';
  import Modal from './Modal.svelte';
  import ShareSetDialog from './ShareSetDialog.svelte';
  import Thumb from './Thumb.svelte';

  let { cards, send }: { cards: SetCard[]; send: (action: Action) => void } = $props();

  /** The set whose actions are open, and whether its share choice is. */
  let acting = $state<SetCard | null>(null);
  let sharing = $state<SetCard | null>(null);

  function act(action: Action): void {
    acting = null;
    send(action);
  }
</script>

<ul class="cards">
  {#each cards as card (card.id)}
    <li class="card">
      <button type="button" class="open" onclick={() => send({ type: 'OpenSet', set_id: card.id })}>
        <span class="previews" aria-hidden="true">
          {#each card.previews.slice(0, 3) as preview, i (i)}
            <span class="thumb"><Thumb name={preview} /></span>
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

{#if sharing !== null}
  <ShareSetDialog
    setId={sharing.id}
    hasDrawings={sharing.has_drawings}
    {send}
    onClose={() => (sharing = null)}
  />
{/if}

<style>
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
  .sheet {
    display: grid;
    gap: var(--space-s);
  }
</style>
