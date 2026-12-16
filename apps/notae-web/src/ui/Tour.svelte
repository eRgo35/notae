<script lang="ts">
  // The first-run tour (#164, T7, Tour.kt): four cards (the library, press and hold to select, sets, reading) over
  // the library. Skip on every card and Next on the last send TourFinished; Back returns a card (none before the
  // first). Escape and the browser's Back (which reaches an open dialog as its cancel, lib/history.ts) return a card
  // too, and on the first finish the tour as Skip does. A modal dialog named by its card: what is under it takes no
  // clicks, keys or reading, and a polite live region reads out each new card.
  import type { Action } from '../lib/core/types';
  import { t } from '../lib/i18n';
  import type { StringKey } from '../lib/strings.gen';
  import Icon from './Icon.svelte';

  let { send }: { send: (action: Action) => void } = $props();

  const CARDS: {
    id: 'library' | 'select' | 'sets' | 'reading';
    title: StringKey;
    body: StringKey;
  }[] = [
    { id: 'library', title: 'tour_library_title', body: 'tour_library_body' },
    { id: 'select', title: 'web_tour_select_title', body: 'web_tour_select_body' },
    { id: 'sets', title: 'tour_sets_title', body: 'tour_sets_body' },
    { id: 'reading', title: 'tour_reading_title', body: 'web_tour_reading_body' },
  ];

  let index = $state(0);
  /** Which way the last change went: Next brings a card in from the end, Back from the start. */
  let way = $state<1 | -1>(1);
  let dialog = $state<HTMLDialogElement>();
  let nextButton = $state<HTMLButtonElement>();
  let finished = false;
  const card = $derived(CARDS[index]!);
  const position = $derived(t('tour_position', index + 1, CARDS.length));

  $effect(() => {
    if (dialog !== undefined && !dialog.open) dialog.showModal();
  });

  /** Once only: a double Skip, or Skip then Next, must not finish it twice. */
  function finish(): void {
    if (finished) return;
    finished = true;
    send({ type: 'TourFinished' });
  }

  function next(): void {
    if (index === CARDS.length - 1) {
      finish();
      return;
    }
    way = 1;
    index++;
  }

  /** Back, Escape and the browser's Back: a card back, or out of the tour from the first. */
  function back(): void {
    if (index === 0) {
      finish();
      return;
    }
    way = -1;
    index--;
    // Back is disabled on the first card: the keyboard must not fall to the page under the dialog.
    if (index === 0) nextButton?.focus();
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
  <div class="top">
    <button type="button" class="text skip" onclick={finish}>{t('tour_skip')}</button>
  </div>
  <div class="middle">
    {#key index}
      <div class="card" style:--way={way}>
        <h1 id="tour-title">{t(card.title)}</h1>
        <p id="tour-body">{t(card.body)}</p>
        <div class="picture {card.id}" aria-hidden="true">
          {#if card.id === 'library'}
            <div class="search"><Icon name="search" /><span class="line"></span></div>
          {:else if card.id === 'select'}
            <div class="head"><span class="check on"></span><span class="line strong"></span></div>
          {/if}
          {#if card.id === 'library' || card.id === 'select'}
            <div class="thumbs">
              {#each [0, 1, 2, 3, 4, 5] as i (i)}
                <div class="thumb">
                  {#if card.id === 'select'}
                    <span class="check" class:on={i === 0 || i === 4}></span>
                    {#if i === 4}<span class="press"></span>{/if}
                  {/if}
                </div>
              {/each}
            </div>
          {:else if card.id === 'sets'}
            {#each [0, 1, 2] as i (i)}
              <div class="set">
                <span class="mark"><Icon name="sets" /></span>
                <span class="lines">
                  <span class="line strong"></span><span class="line"></span>
                </span>
              </div>
            {/each}
          {:else}
            <div class="page">
              {#each [0, 1, 2, 3] as i (i)}<span class="staff"></span>{/each}
              <span class="edge"><Icon name="next" /></span>
            </div>
          {/if}
        </div>
      </div>
    {/key}
    <div class="dots" role="img" aria-label={position}>
      {#each CARDS as shown, i (shown.id)}
        <span class:on={i === index}></span>
      {/each}
    </div>
  </div>
  <div class="bottom">
    <button type="button" class="pill" disabled={index === 0} onclick={back}>
      {t('tour_back')}
    </button>
    <button type="button" class="pill primary" bind:this={nextButton} onclick={next}>
      {t('tour_next')}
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
    display: flex;
    flex-direction: column;
    gap: 0;
  }
  .top {
    display: flex;
    justify-content: flex-end;
    padding: var(--space-s) var(--space-l) 0;
  }
  .skip {
    color: var(--text);
  }
  .middle {
    display: flex;
    flex: 1;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    min-height: 0;
    overflow: auto;
    padding: 0 var(--space-l);
  }
  .card {
    display: flex;
    flex-direction: column;
    align-items: center;
    width: 100%;
    text-align: center;
  }
  h1 {
    margin: 0;
    font-size: 2rem;
    font-weight: 600;
  }
  .card p {
    max-width: 520px;
    margin: 10px 0 36px;
    color: var(--text-muted);
    font-size: 1rem;
    line-height: 1.45;
  }
  .picture {
    box-sizing: border-box;
    display: flex;
    flex-direction: column;
    gap: 12px;
    width: min(420px, 100%);
    height: 280px;
    padding: 22px;
    border-radius: 28px;
    background: var(--surface);
  }
  .line {
    display: block;
    width: 96px;
    height: 8px;
    border-radius: 4px;
    background: color-mix(in srgb, var(--text-muted) 40%, transparent);
  }
  .line.strong {
    width: 80px;
    background: color-mix(in srgb, var(--text) 70%, transparent);
  }
  .search {
    display: flex;
    align-items: center;
    gap: 10px;
    height: 36px;
    padding: 0 12px;
    border-radius: 18px;
    background: var(--field);
    color: var(--text-muted);
  }
  .search :global(svg) {
    width: 18px;
    height: 18px;
  }
  .head {
    display: flex;
    align-items: center;
    gap: 10px;
  }
  .thumbs {
    display: grid;
    flex: 1;
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 12px;
  }
  .thumb {
    position: relative;
    border-radius: 12px;
    background:
      repeating-linear-gradient(
          transparent 0 9px,
          color-mix(in srgb, var(--text-muted) 60%, transparent) 9px 10px
        )
        12% 30% / 76% 60% no-repeat,
      var(--field);
  }
  .check {
    display: inline-block;
    box-sizing: border-box;
    width: 22px;
    height: 22px;
    border: 2px solid var(--text-muted);
    border-radius: 50%;
  }
  .thumb .check {
    position: absolute;
    top: 6px;
    left: 6px;
  }
  .check.on {
    border-color: var(--accent);
    background: var(--accent);
  }
  .press {
    position: absolute;
    inset: 50% auto auto 50%;
    width: 48px;
    height: 48px;
    border: 2px solid var(--accent);
    border-radius: 50%;
    background: color-mix(in srgb, var(--accent) 25%, transparent);
    transform: translate(-50%, -50%);
  }
  .set {
    display: flex;
    flex: 1;
    align-items: center;
    gap: 14px;
  }
  .set .mark {
    display: grid;
    place-items: center;
    width: 44px;
    height: 44px;
    border-radius: 12px;
    background: var(--accent-soft);
    color: var(--accent);
  }
  .lines {
    display: grid;
    gap: 8px;
  }
  .page {
    position: relative;
    display: flex;
    flex: 1;
    flex-direction: column;
    justify-content: space-evenly;
    padding: 12px 56px 12px 16px;
    border-radius: 12px;
    background: var(--paper);
    box-shadow: var(--page-shadow);
  }
  .staff {
    height: 18px;
    background: repeating-linear-gradient(#55555b 0 1px, transparent 1px 4px);
  }
  .edge {
    position: absolute;
    top: 0;
    right: 0;
    bottom: 0;
    display: grid;
    place-items: center;
    width: 44px;
    border-radius: 0 12px 12px 0;
    background: color-mix(in srgb, var(--accent) 25%, transparent);
    color: var(--accent);
  }
  .dots {
    display: flex;
    gap: 6px;
    margin-top: 40px;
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
    justify-content: space-between;
    padding: 12px 40px 28px;
  }
  .pill {
    min-height: 44px;
    padding: 0 20px;
    border: none;
    border-radius: 22px;
    background: var(--field);
    color: var(--text);
    font: inherit;
    cursor: pointer;
  }
  .pill.primary {
    align-self: auto;
    background: var(--accent);
    color: var(--on-accent);
    font-weight: 600;
  }
  .pill:disabled {
    opacity: 0.4;
    cursor: default;
  }
  @media (max-width: 599.98px) {
    h1 {
      font-size: 1.75rem;
    }
    .card p {
      margin-bottom: var(--space-l);
    }
    .picture {
      height: 190px;
    }
    .dots {
      margin-top: var(--space-l);
    }
    .bottom {
      padding: 12px var(--space-m) var(--space-m);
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
