<script lang="ts">
  // One score in the library, as a line (Compact), a card with the top half of its first page (Normal) or with the
  // whole page (Relaxed): its number, title and composer. A tap opens it; its
  // ⋮ shows its details ([onMore]). Where scores can be
  // picked ([onPick]), a press held 500 ms (mouse or touch) or a Ctrl-click or ⌘-click picks it and a Shift-click picks
  // the range up to it; while picking ([picked] not null) it shows a check circle and a tap picks it or puts it back.
  import type { LibraryView, Row } from '../lib/core/types';
  import { t } from '../lib/i18n';
  import Icon from './Icon.svelte';
  import Thumb from './Thumb.svelte';

  let {
    row,
    view,
    selected,
    onOpen,
    onMore,
    picked = null,
    onPick,
  }: {
    row: Row;
    view: LibraryView;
    selected: boolean;
    onOpen: () => void;
    onMore: () => void;
    /** Whether it is picked while picking; null when not picking. */
    picked?: boolean | null;
    onPick?: (how: 'toggle' | 'range') => void;
  } = $props();

  const byline = $derived(
    [
      row.number,
      row.missing ? t('score_missing') : row.composer,
      row.just_opened ? t('just_opened') : null,
    ]
      .filter((part) => part !== null)
      .join(' · '),
  );

  /** How long a press is held to pick (One UI's long press), and how far it may move before it is a scroll. */
  const LONG_PRESS_MS = 500;
  const SLOP_PX = 10;
  let held: { timer: ReturnType<typeof setTimeout>; x: number; y: number } | null = null;
  /** The press just picked this score: the click that ends it does nothing more. */
  let longPressed = false;

  function pressStart(event: PointerEvent): void {
    longPressed = false;
    if (onPick === undefined || !event.isPrimary || event.button > 0) return;
    pressEnd();
    const timer = setTimeout(() => {
      held = null;
      longPressed = true;
      onPick?.('toggle');
    }, LONG_PRESS_MS);
    held = { timer, x: event.clientX, y: event.clientY };
  }

  function pressMove(event: PointerEvent): void {
    if (held === null) return;
    if (Math.hypot(event.clientX - held.x, event.clientY - held.y) > SLOP_PX) pressEnd();
  }

  function pressEnd(): void {
    if (held !== null) clearTimeout(held.timer);
    held = null;
  }

  function clicked(event: MouseEvent): void {
    if (longPressed) {
      longPressed = false;
      return;
    }
    if (onPick !== undefined && event.shiftKey) onPick('range');
    else if (onPick !== undefined && (event.ctrlKey || event.metaKey || picked !== null))
      onPick('toggle');
    else onOpen();
  }
</script>

<button
  type="button"
  class="row"
  data-selection-id={row.selection_id}
  class:card={view !== 'List'}
  class:relaxed={view === 'Relaxed'}
  class:missing={row.missing}
  class:pickable={onPick !== undefined}
  aria-current={selected ? 'true' : undefined}
  aria-pressed={picked === null ? undefined : picked}
  onclick={clicked}
  onpointerdown={pressStart}
  onpointermove={pressMove}
  onpointerup={pressEnd}
  onpointercancel={pressEnd}
  onpointerleave={pressEnd}
  oncontextmenu={(event) => {
    // A long press on a touch screen would open the browser's menu over the picked score.
    if (longPressed || held !== null) event.preventDefault();
  }}
>
  <span class="thumb"><Thumb name={row.thumbnail} /></span>
  {#if row.position !== null}<span class="place">{row.position}</span>{/if}
  {#if picked !== null}
    <span class="check" class:on={picked} aria-hidden="true">
      {#if picked}<Icon name="check" />{/if}
    </span>
  {/if}
  <span class="text">
    <span class="title">
      {row.title}
      {#if row.favorite}
        <span class="mark">
          <Icon name="star-filled" /><span class="sr">{t('section_favorites')}</span>
        </span>
      {/if}
      {#if row.set_note !== null}
        <span class="mark"><Icon name="note" /><span class="sr">{t('has_set_note')}</span></span>
      {/if}
    </span>
    {#if byline !== ''}<span class="byline">{byline}</span>{/if}
  </span>
</button>
{#if picked === null}
  <button
    type="button"
    class="icon more"
    class:on-card={view !== 'List'}
    aria-label={t('score_more_actions', row.title)}
    onclick={onMore}
  >
    <Icon name="more" />
  </button>
{/if}

<style>
  .row {
    position: relative;
    box-sizing: border-box;
    display: flex;
    align-items: center;
    gap: var(--space-m);
    width: 100%;
    min-height: 64px;
    padding: var(--space-s) var(--space-m);
    border: none;
    border-radius: var(--radius);
    background: none;
    color: var(--text);
    font: inherit;
    text-align: start;
    cursor: pointer;
  }
  /* Inside the score's own box, which clips what is drawn outside it (Library.svelte, content-visibility). */
  .row:focus-visible {
    outline-offset: -2px;
  }
  .row[aria-current='true'] {
    background: var(--accent-soft);
  }
  .thumb {
    flex: none;
    width: 36px;
    aspect-ratio: 3 / 4;
    overflow: hidden;
    border-radius: var(--space-xs);
    background: var(--field);
  }
  .text {
    display: grid;
    gap: var(--space-xs);
    min-width: 0;
  }
  .title {
    font-weight: 600;
    /* The language's own hyphenation first (the page's `lang` follows the app); a break anywhere only when a word still does not fit. */
    hyphens: auto;
    overflow-wrap: anywhere;
  }
  .mark {
    display: inline-flex;
    vertical-align: -3px;
    color: var(--accent);
  }
  .mark :global(svg) {
    width: 16px;
    height: 16px;
  }
  .byline {
    color: var(--text-muted);
    font-size: var(--text-s);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .missing .byline {
    color: var(--error);
  }
  .card {
    flex-direction: column;
    align-items: stretch;
    height: 100%;
    padding: var(--space-s);
    background: var(--surface);
  }
  /* Normal: the top half of the page (Android's SCORE_CARD_ASPECT / 2); Relaxed: the whole page. */
  .card .thumb {
    width: 100%;
    aspect-ratio: 1 / 0.65;
    border-radius: var(--space-s);
    box-shadow: inset 0 0 0 1px var(--line);
  }
  .relaxed .thumb {
    aspect-ratio: 1 / 1.3;
  }
  .relaxed .thumb :global(img) {
    object-fit: contain;
  }
  /* The ⋮ stands over the row's end, which keeps its room; the list's item is its box (Library.svelte, SetView.svelte). */
  .more {
    position: absolute;
    inset-block: 0;
    inset-inline-end: 0;
    margin-block: auto;
  }
  .more.on-card {
    inset-block: auto 0;
    margin-block: 0;
  }
  .text {
    padding-inline-end: 40px;
  }
  /* The place in the set, at the page's top corner. */
  .place {
    position: absolute;
    top: calc(var(--space-s) + 8px);
    left: calc(var(--space-s) + 8px);
    min-width: 28px;
    box-sizing: border-box;
    padding: 4px 8px;
    border-radius: 14px;
    background: var(--accent-soft);
    color: var(--on-accent-soft, var(--text));
    font-size: var(--text-s);
    font-weight: 600;
    text-align: center;
  }
  /* A press held to pick selects no text and opens no callout. */
  .pickable {
    -webkit-touch-callout: none;
    user-select: none;
  }
  /* The check circle while picking (T3): a ring over the page, accent with a tick when picked; it scales in from 0.6
     (W4, Short). In a line it stands before the text; on a card at the page's top corner. */
  .check {
    box-sizing: border-box;
    display: grid;
    flex: none;
    place-items: center;
    order: -1;
    width: 24px;
    height: 24px;
    border: 2px solid var(--text-muted);
    border-radius: 50%;
    background: var(--surface);
    color: var(--on-accent);
    animation: check-in var(--motion-short) var(--ease-standard) both;
  }
  .check.on {
    border-color: var(--accent);
    background: var(--accent);
  }
  .check :global(svg) {
    width: 16px;
    height: 16px;
    stroke-width: 3;
  }
  .card .check {
    position: absolute;
    top: calc(var(--space-s) + 8px);
    left: calc(var(--space-s) + 8px);
    border-color: #fff;
    background: rgb(0 0 0 / 0.35);
  }
  .card .check.on {
    border-color: var(--accent);
    background: var(--accent);
  }
  .row[aria-pressed='true'] {
    background: var(--accent-soft);
  }
  @keyframes check-in {
    from {
      opacity: 0;
      transform: scale(0.6);
    }
  }
  @media (prefers-reduced-motion: reduce) {
    .check {
      animation: none;
    }
  }
  .card .text {
    padding: 0 var(--space-xs) var(--space-xs);
  }
</style>
