<script lang="ts">
  // The first-run tour (#164, #189, T7, Tour.kt): four cards (the library, selecting several, sets, reading), each with
  // its picture on a lit stage, its words, and one row of the dots, a flat Skip and a round Next, which on the last card
  // grows into the button that starts the app; that and Skip send TourFinished. There is no Back button: Escape, the browser's Back
  // (which reaches an open dialog as its cancel, lib/history.ts) and a finger's swipe towards the end return a card,
  // and the first two on the first card finish the tour as Skip does. A swipe towards the start is Next, never past the
  // last card. A modal dialog named by its card: what is under it takes no clicks, keys or reading, and a polite live
  // region reads out each new card. The pictures are small copies of the real screens, in the app's own words.
  import type { Action } from '../lib/core/types';
  import { setDetail } from '../lib/format';
  import { t, tp } from '../lib/i18n';
  import type { StringKey } from '../lib/strings.gen';
  import Icon from './Icon.svelte';

  let { send }: { send: (action: Action) => void } = $props();

  const CARDS: {
    id: 'library' | 'select' | 'sets' | 'reading';
    title: StringKey;
    body: StringKey;
  }[] = [
    { id: 'library', title: 'tour_library_title', body: 'tour_library_body' },
    { id: 'select', title: 'tour_select_title', body: 'web_tour_select_body' },
    { id: 'sets', title: 'tour_sets_title', body: 'tour_sets_body' },
    { id: 'reading', title: 'tour_reading_title', body: 'web_tour_reading_body' },
  ];

  /** The library's own words in the pictures: a section, a set and its pieces, as a choir's library has them. */
  const SECTION = 'Pieśni';
  const SET = 'Pasterka';
  const SET_DATE = '2026-12-24';
  const PIECES = [
    ['Wśród nocnej ciszy', 'Pieśni · 12'],
    ['Adeste Fideles', 'Pieśni · 1'],
    ['Transeamus', '119 · Schola'],
  ] as const;

  /** How far a finger goes across the card, in CSS pixels, before it turns it. */
  const SWIPE = 48;

  let index = $state(0);
  /** Which way the last change went: Next brings a card in from the end, a step back from the start. */
  let way = $state<1 | -1>(1);
  let dialog = $state<HTMLDialogElement>();
  let nextButton = $state<HTMLButtonElement>();
  let finished = false;
  /** Where a finger came down on the card, or null. */
  let downAt: number | null = null;
  const card = $derived(CARDS[index]!);
  const last = $derived(index === CARDS.length - 1);
  const position = $derived(t('tour_position', index + 1, CARDS.length));

  $effect(() => {
    if (dialog === undefined || dialog.open) return;
    dialog.showModal();
    nextButton?.focus();
  });

  // Skip is gone on the last card: the keyboard must not fall to the page under the dialog.
  $effect(() => {
    if (last && dialog?.open && !dialog.contains(document.activeElement)) nextButton?.focus();
  });

  /** Once only: a double Skip, or Skip then Done, must not finish it twice. */
  function finish(): void {
    if (finished) return;
    finished = true;
    send({ type: 'TourFinished' });
  }

  function next(): void {
    if (last) return;
    way = 1;
    index++;
  }

  /** Escape and the browser's Back: a card back, or out of the tour from the first. */
  function back(): void {
    if (index === 0) {
      finish();
      return;
    }
    way = -1;
    index--;
  }

  function keyDown(event: KeyboardEvent): void {
    if (event.key !== 'Escape') return;
    // Kept from the dialog, which would close itself.
    event.preventDefault();
    back();
  }

  function cancel(event: Event): void {
    event.preventDefault();
    back();
  }

  // Closed some other way (a browser that will not let a cancel be refused): the tour is over all the same.
  function closed(): void {
    if (!finished) finish();
  }

  // A finger's swipe (not a mouse's drag): towards the start of the line reads on, towards the end goes back.
  function pointerDown(event: PointerEvent): void {
    downAt = event.pointerType === 'mouse' ? null : event.clientX;
  }

  function pointerUp(event: PointerEvent): void {
    if (downAt === null) return;
    const rtl = dialog !== undefined && getComputedStyle(dialog).direction === 'rtl';
    const along = (downAt - event.clientX) * (rtl ? -1 : 1);
    downAt = null;
    if (along > SWIPE) next();
    else if (along < -SWIPE && index > 0) back();
  }
</script>

<dialog
  bind:this={dialog}
  class="tour"
  aria-labelledby="tour-title"
  aria-describedby="tour-body"
  onkeydown={keyDown}
  oncancel={cancel}
  onclose={closed}
>
  <div
    class="middle"
    role="presentation"
    onpointerdown={pointerDown}
    onpointerup={pointerUp}
    onpointercancel={() => (downAt = null)}
  >
    <div class="stage" aria-hidden="true"></div>
    {#key index}
      <div class="card" style:--way={way}>
        <div class="words">
          <h1 id="tour-title">{t(card.title)}</h1>
          <p id="tour-body">{t(card.body)}</p>
        </div>
        <div class="picture {card.id}" aria-hidden="true">
          {#if card.id === 'library'}
            <div class="bar">
              <span class="heading">
                <b>{t('section_all')}</b>
                <small>{tp('library_scores', 223, 223)}</small>
              </span>
              <Icon name="search" /><Icon name="more" />
            </div>
            <div class="chips">
              {#each ['all_sections', 'all_composers', 'sort_number'] as const as chip (chip)}
                <span class="chip">{t(chip)}<Icon name="down" /></span>
              {/each}
            </div>
            <span class="section">{SECTION}</span>
            <div class="thumbs">
              {#each [0, 1, 2] as i (i)}<span class="thumb"></span>{/each}
            </div>
            <div class="menu">
              <span>{t('selection_select')}</span>
              <span>{t('library_layout')}<em>{t('layout_relaxed')}</em></span>
              <span>{t('screen_settings')}</span>
            </div>
          {:else if card.id === 'select'}
            <b class="heading">{tp('selection_count', 2, 2)}</b>
            <span class="all"><span class="check"></span>{t('selection_all')}</span>
            <div class="thumbs">
              {#each [0, 1, 2, 3, 4, 5] as i (i)}
                <span class="thumb">
                  <span class="check" class:on={i === 0 || i === 2}>
                    {#if i === 0 || i === 2}<Icon name="check" />{/if}
                  </span>
                </span>
              {/each}
            </div>
            <div class="actions">
              <span><Icon name="star" />{t('selection_favorite')}</span>
              <span><Icon name="sets" />{t('selection_add_to_set')}</span>
              <span><Icon name="share" />{t('selection_share')}</span>
              <!-- One score's details only: with two picked it waits, as on the real bar. -->
              <span class="off"><Icon name="info" />{t('selection_details')}</span>
            </div>
          {:else if card.id === 'sets'}
            <span class="heading">
              <b>{SET}</b>
              <small>{setDetail(SET_DATE, PIECES.length, 0)}</small>
            </span>
            {#each PIECES as [title, detail], i (title)}
              <div class="piece">
                <span class="ordinal">{i + 1}</span>
                <span class="words"><b>{title}</b><small>{detail}</small></span>
                <span class="page"></span>
              </div>
            {/each}
          {:else}
            <small class="counter">{t('viewer_page_of', 2, 4)}</small>
            <div class="reader">
              <span class="edge"></span>
              <span class="page">
                {#each [0, 1, 2, 3] as i (i)}<span class="staff" class:on={i === 1}></span>{/each}
              </span>
              <span class="edge touched"></span>
            </div>
          {/if}
        </div>
      </div>
    {/key}
  </div>
  <div class="bottom">
    <div class="dots" role="img" aria-label={position}>
      {#each CARDS as shown, i (shown.id)}<span class:on={i === index}></span>{/each}
    </div>
    {#if !last}
      <button type="button" class="text skip" onclick={finish}>{t('tour_skip')}</button>
    {/if}
    <!-- One button: the round Next grows into the words that start the app. -->
    <button
      type="button"
      class="go"
      class:last
      aria-label={t(last ? 'tour_done' : 'tour_next')}
      bind:this={nextButton}
      onclick={() => (last ? finish() : next())}
    >
      <span class="label" aria-hidden="true">{t('tour_done')}</span>
      <span class="arrow" aria-hidden="true"><Icon name="next" /></span>
    </button>
  </div>
  <p class="sr" aria-live="polite">{t(card.title)}. {position}</p>
</dialog>

<style>
  dialog.tour {
    box-sizing: border-box;
    width: 100vw;
    max-width: none;
    height: 100dvh;
    max-height: none;
    margin: 0;
    padding: 0;
    border-radius: 0;
    background: var(--bg);
  }
  dialog.tour[open] {
    display: grid;
    grid-template: minmax(0, 1.25fr) minmax(0, 1fr) auto / minmax(0, 1fr);
    gap: 0;
  }
  .middle {
    position: relative;
    display: grid;
    grid-row: 1 / 3;
    grid-template: subgrid / minmax(0, 1fr);
    /* The browser scrolls up and down; a sideways swipe is the tour's. */
    touch-action: pan-y;
  }
  /* The accent, deeper towards a corner, with faint staff lines across it; it stays while the cards change. */
  .stage {
    grid-area: 1 / 1;
    overflow: hidden;
    border-radius: 0 0 36px 36px;
    background:
      repeating-linear-gradient(
        172deg,
        transparent 0 13px,
        color-mix(in srgb, var(--accent) 12%, transparent) 13px 14px
      ),
      linear-gradient(
        135deg,
        var(--accent-soft),
        color-mix(in srgb, var(--accent-soft) 45%, var(--accent))
      );
  }
  .card {
    display: grid;
    grid-area: 1 / 1 / 3 / 2;
    grid-template: subgrid / subgrid;
    min-height: 0;
  }
  .words {
    grid-row: 2;
    align-self: center;
    max-height: 100%;
    overflow: auto;
    padding: var(--space-m) clamp(24px, 6vw, 64px);
  }
  h1 {
    margin: 0;
    font-size: clamp(2rem, 4.5vw, 2.75rem);
    font-weight: 700;
    letter-spacing: -0.02em;
    line-height: 1.15;
  }
  .words p {
    max-width: 520px;
    margin: 12px 0 0;
    color: var(--text-muted);
    font-size: 1.0625rem;
    line-height: 1.47;
  }
  .picture {
    position: relative;
    box-sizing: border-box;
    display: flex;
    flex-direction: column;
    gap: 8px;
    grid-row: 1;
    place-self: center;
    width: min(480px, 100% - 48px);
    height: min(340px, 100% - 48px);
    padding: 16px 18px;
    overflow: hidden;
    border-radius: 28px;
    box-shadow: 0 16px 40px rgb(0 0 0 / 0.22);
    background: var(--surface);
    color: var(--text);
    text-align: start;
    white-space: nowrap;
  }
  .picture :global(svg) {
    flex: none;
    width: 18px;
    height: 18px;
  }
  .heading {
    display: grid;
    flex: 1;
    line-height: 1.25;
  }
  .heading b,
  b.heading {
    flex: none;
    font-size: 18px;
    font-weight: 600;
  }
  small {
    color: var(--text-muted);
    font-size: 11px;
  }
  .bar {
    display: flex;
    align-items: center;
    gap: 10px;
  }
  .chips {
    display: flex;
    gap: 6px;
  }
  .chip {
    display: inline-flex;
    flex: none;
    align-items: center;
    gap: 2px;
    padding: 4px 8px;
    border-radius: 999px;
    background: var(--bg);
    font-size: 10px;
  }
  .chip :global(svg) {
    width: 10px;
    height: 10px;
  }
  .section {
    color: var(--accent);
    font-size: 11px;
    font-weight: 600;
  }
  .thumbs {
    display: grid;
    flex: 1;
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 8px;
  }
  .thumb,
  .page {
    position: relative;
    box-sizing: border-box;
    border: 1px solid var(--line);
    border-radius: 6px;
    background:
      repeating-linear-gradient(
          transparent 0 9px,
          color-mix(in srgb, var(--text-muted) 60%, transparent) 9px 10px
        )
        12% 40% / 76% 60% no-repeat,
      var(--paper);
  }
  .menu {
    position: absolute;
    top: 50px;
    inset-inline-end: 18px;
    display: grid;
    width: 150px;
    padding: 4px 0;
    border-radius: 14px;
    background: var(--surface);
    box-shadow: 0 4px 16px rgb(0 0 0 / 0.25);
    font-size: 11px;
  }
  .menu span {
    display: flex;
    justify-content: space-between;
    padding: 5px 12px;
  }
  .menu em {
    color: var(--accent);
    font-size: 10px;
    font-style: normal;
  }
  .check {
    display: inline-block;
    box-sizing: border-box;
    width: 16px;
    height: 16px;
    border: 1.5px solid var(--text-muted);
    border-radius: 50%;
  }
  .thumb .check {
    position: absolute;
    top: 4px;
    inset-inline-end: 4px;
  }
  .check.on {
    display: inline-grid;
    place-items: center;
    border-color: var(--accent);
    background: var(--accent);
    color: var(--on-accent);
  }
  .check.on :global(svg) {
    width: 11px;
    height: 11px;
  }
  .all {
    display: inline-grid;
    justify-items: center;
    align-self: flex-start;
    font-size: 9px;
  }
  .actions {
    display: grid;
    grid-template-columns: repeat(4, minmax(0, 1fr));
    font-size: 8px;
  }
  .actions span {
    display: grid;
    justify-items: center;
  }
  .actions :global(svg) {
    width: 14px;
    height: 14px;
  }
  .actions .off {
    color: var(--text-muted);
  }
  .piece {
    display: flex;
    flex: 1;
    align-items: center;
    gap: 10px;
    min-height: 0;
  }
  .ordinal {
    display: grid;
    flex: none;
    place-items: center;
    width: 24px;
    height: 24px;
    border-radius: 50%;
    background: var(--accent-soft);
    color: var(--accent);
    font-size: 11px;
    font-weight: 600;
  }
  .words {
    display: grid;
    flex: 1;
    font-size: 13px;
    line-height: 1.25;
  }
  .words b {
    font-weight: 500;
  }
  .words small {
    font-size: 10px;
  }
  .piece .page {
    height: 100%;
    aspect-ratio: 0.75;
  }
  .counter {
    align-self: flex-end;
    font-size: 10px;
  }
  .reader {
    display: flex;
    flex: 1;
    gap: 10px;
    min-height: 0;
  }
  .edge {
    display: grid;
    flex: 0.3;
    place-items: center;
    border: 1.5px dashed var(--accent);
    border-radius: 12px;
    background: color-mix(in srgb, var(--accent-soft) 60%, transparent);
  }
  .edge.touched::after {
    content: '';
    width: 30px;
    height: 30px;
    box-sizing: border-box;
    border: 2px solid var(--accent);
    border-radius: 50%;
    background: color-mix(in srgb, var(--accent) 25%, transparent);
  }
  .reader .page {
    display: flex;
    flex-direction: column;
    justify-content: space-evenly;
    height: 100%;
    aspect-ratio: 0.75;
    margin-inline: auto;
    padding: 6px;
    background: var(--paper);
  }
  .staff {
    height: 9px;
    border-radius: 3px;
    background: repeating-linear-gradient(
      color-mix(in srgb, var(--text-muted) 60%, transparent) 0 1px,
      transparent 1px 4px
    );
  }
  /* The staff Widok nut (Line by line) picks out. */
  .staff.on {
    outline: 1px solid var(--accent);
    background:
      repeating-linear-gradient(var(--accent) 0 1px, transparent 1px 4px), var(--accent-soft);
  }
  .dots {
    display: flex;
    gap: 6px;
  }
  .dots span {
    width: 8px;
    height: 8px;
    border-radius: 4px;
    background: color-mix(in srgb, var(--text-muted) 40%, transparent);
  }
  .dots span.on {
    width: 22px;
    background: var(--accent);
  }
  .bottom {
    display: flex;
    align-items: center;
    gap: var(--space-s);
    padding: 12px clamp(16px, 5vw, 56px) 28px clamp(24px, 6vw, 64px);
  }
  .bottom .dots {
    margin-inline-end: auto;
  }
  .text {
    min-height: 48px;
    padding: 0 var(--space-m);
    border: none;
    border-radius: 24px;
    background: none;
    font: inherit;
    font-size: 1rem;
    font-weight: 600;
    cursor: pointer;
  }
  .skip {
    color: var(--text);
  }
  .go {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    min-width: 60px;
    height: 60px;
    padding: 0;
    border: none;
    border-radius: 30px;
    background: var(--accent);
    color: var(--on-accent);
    font: inherit;
    font-size: 1.0625rem;
    font-weight: 600;
    white-space: nowrap;
    cursor: pointer;
    transition: padding var(--motion-medium) var(--ease-emphasized);
  }
  .go.last {
    padding: 0 28px;
  }
  .go span {
    display: grid;
    overflow: hidden;
    transition:
      max-width var(--motion-medium) var(--ease-emphasized),
      opacity var(--motion-medium) var(--ease-emphasized);
  }
  .go .label,
  .go.last .arrow {
    max-width: 0;
    opacity: 0;
  }
  .go.last .label {
    max-width: 14rem;
    opacity: 1;
  }
  .go .arrow {
    max-width: 28px;
  }
  .go :global(svg) {
    width: 28px;
    height: 28px;
  }
  @media (prefers-reduced-motion: reduce) {
    .go,
    .go span {
      transition: none;
    }
  }
  @media (max-width: 599.98px) {
    .picture {
      height: min(220px, 100% - 48px);
    }
    /* A phone shows one row of thumbnails, so the words keep their size. */
    .select .thumb:nth-child(n + 4) {
      display: none;
    }
    .bottom {
      padding-bottom: 16px;
    }
  }
  /* A wide window, or a phone on its side: the picture on its stage, the words and the buttons beside it. */
  @media (min-width: 840px), (max-height: 479.98px) {
    dialog.tour[open] {
      box-sizing: border-box;
      grid-template: minmax(0, 1fr) auto / minmax(0, 1.1fr) minmax(0, 1fr);
      padding: 24px;
    }
    .middle {
      grid-area: 1 / 1 / 3 / 3;
      grid-template: subgrid / subgrid;
    }
    .stage {
      grid-area: 1 / 1 / 3 / 2;
      border-radius: 36px;
    }
    .card {
      grid-area: 1 / 1 / 3 / 3;
    }
    .picture {
      grid-area: 1 / 1 / 3 / 2;
    }
    .words {
      grid-area: 1 / 2;
    }
    .bottom {
      z-index: 1;
      grid-area: 2 / 2;
    }
  }
  @media (max-height: 479.98px) {
    dialog.tour[open] {
      padding: 12px;
    }
    h1 {
      font-size: 1.625rem;
    }
  }
  /* A new card comes in from the side it travels from (Medium, emphasized), as Android's. */
  @media (prefers-reduced-motion: no-preference) {
    .card {
      animation: card-in var(--motion-medium) var(--ease-emphasized) both;
    }
  }
  @media (prefers-reduced-motion: reduce) {
    .card {
      animation: card-fade var(--motion-short) linear both;
    }
  }
  @keyframes card-in {
    from {
      opacity: 0;
      transform: translateX(calc(var(--way) * var(--motion-shift)));
    }
  }
  @keyframes card-fade {
    from {
      opacity: 0;
    }
  }
</style>
