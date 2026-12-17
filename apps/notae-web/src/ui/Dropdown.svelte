<script lang="ts" module>
  /** A row: a choice ([checked] says whether it is the current one) or, without [checked], an action. */
  export type Entry = {
    name: string;
    /** A number after the name, muted (a composer's scores). */
    count?: number;
    checked?: boolean;
    disabled?: boolean;
    run: () => void;
  };
</script>

<script lang="ts">
  // A button whose menu drops down from it (#214), looking and moving as the library's ⋮ (LibraryMenu.svelte): plain
  // one-line rows of 52 px and 15 px text on a surface rounded 24 px, at least 220 px wide or as wide as its longest
  // name, growing from the button. The library's filters (a radio list, the current choice ticked) and the set's ⋮
  // use it. It sits over everything (a popover), so the scrolling row of filters does not cut it off, and a long list
  // scrolls inside it, as tall as the window leaves room for. The keyboard works it as the ⋮: arrows, Home and End move
  // through it, Escape and a press elsewhere close it and give the keyboard back to the button.
  //
  // With [sheet], in a window under 600 px wide it is a bottom sheet instead, as the Android phone's (FilterRow.kt's
  // ChoiceSheet on ActionSheet.kt): a modal dialog on the bottom edge, at most 640 px wide, rounded 26 px on its top
  // corners and padded 28, with a 32 by 4 drag handle, the title in 22 px and the choices as 56 px radio rows, the list
  // scrolling once taller than the window less 200 px. It rises from the bottom edge over Medium and drops back over
  // Short (closeDialog() in motion.ts); with less motion it fades. A tap on the scrim, Escape, Back and a drag down close
  // it, and the keyboard goes back to the button.
  import { flushSync, type Snippet } from 'svelte';
  import { MediaQuery } from 'svelte/reactivity';
  import { closeDialog, duration, motion } from '../lib/motion';
  import Icon from './Icon.svelte';

  let {
    label,
    entries,
    buttonLabel,
    buttonClass,
    title,
    pressed,
    sheet,
    children,
  }: {
    /** The menu's name, for screen readers. */
    label: string;
    entries: Entry[];
    buttonLabel: string;
    buttonClass: string;
    title?: string;
    pressed?: boolean;
    /** In a window under 600 px wide, a bottom sheet titled [label] instead of the menu. */
    sheet?: boolean;
    /** The button's content. */
    children: Snippet;
  } = $props();

  /** The window's end edges the menu keeps from. */
  const EDGE = 10;
  /** A sheet let go past this share of its height, or flung down this fast (px/ms), closes (NotaeDialog.kt's). */
  const DISMISS_FRACTION = 0.3;
  const FLING = 1;

  const id = $props.id();
  const wide = new MediaQuery('(min-width: 600px)');
  const dialog = $derived(sheet === true && !wide.current);
  const radio = $derived(entries.some((entry) => entry.checked !== undefined));
  let open = $state(false);
  let button = $state<HTMLButtonElement>();
  let menu = $state<HTMLElement>();
  let bottom = $state<HTMLDialogElement>();

  const enabled = (): HTMLElement[] => [
    ...((dialog ? bottom : menu)?.querySelectorAll<HTMLElement>(
      '[role^="menuitem"]:not(:disabled), [role="radio"]',
    ) ?? []),
  ];

  /** Puts the menu under the button: from its start, or its end where the window has no room. */
  function place(): void {
    if (button === undefined || menu === undefined) return;
    const box = button.getBoundingClientRect();
    const width = menu.offsetWidth;
    const rtl = getComputedStyle(button).direction === 'rtl';
    const start = rtl ? box.right - width : box.left;
    const fits = start >= EDGE && start + width <= window.innerWidth - EDGE;
    const at = fits ? start : rtl ? box.left : box.right - width;
    const left = Math.max(EDGE, Math.min(at, window.innerWidth - EDGE - width));
    const top = box.bottom + 4;
    menu.style.left = `${left}px`;
    menu.style.top = `${top}px`;
    menu.style.maxHeight = `${Math.max(0, window.innerHeight - top - EDGE)}px`;
    // It grows from the edge it shares with the button.
    const fromEnd = Math.abs(left + width - box.right) < Math.abs(left - box.left);
    menu.style.transformOrigin = `top ${fromEnd ? 'right' : 'left'}`;
  }

  /** Opens the menu with the keyboard on its current choice, else its first row or its last. */
  function show(at: 'first' | 'last' = 'first'): void {
    if (dialog) {
      bottom?.showModal();
      (bottom?.querySelector<HTMLElement>('[aria-checked="true"]') ?? enabled()[0])?.focus();
      return;
    }
    open = true;
    flushSync();
    menu?.showPopover();
    place();
    const all = enabled();
    const chosen = menu?.querySelector<HTMLElement>('[aria-checked="true"]');
    (chosen ?? (at === 'first' ? all[0] : all.at(-1)))?.focus();
  }

  /** Closes the menu; the keyboard goes back to the button. */
  function close(): void {
    open = false;
    button?.focus();
  }

  /** A row's action, once the menu or the sheet is closed. */
  function run(entry: Entry): void {
    if (bottom?.open === true) closeDialog(bottom);
    else close();
    entry.run();
  }

  function buttonKey(event: KeyboardEvent): void {
    if (dialog) return;
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      show(event.key === 'ArrowDown' ? 'first' : 'last');
    }
  }

  function menuKey(event: KeyboardEvent): void {
    const all = enabled();
    const at = all.indexOf(document.activeElement as HTMLElement);
    const to = (index: number) => {
      event.preventDefault();
      all[(index + all.length) % all.length]?.focus();
    };
    if (event.key === 'ArrowDown') to(at + 1);
    else if (event.key === 'ArrowUp') to(at - 1);
    else if (event.key === 'Home') to(0);
    else if (event.key === 'End') to(all.length - 1);
    else if (event.key === 'Tab' && !dialog) open = false;
  }

  // The sheet follows a finger down. From its list only once that is at its top, else the list scrolls; which of the two
  // it is, is settled by the finger's first move, as a browser that has begun to scroll does not give the finger back.
  $effect(() => {
    const sheet = bottom;
    if (sheet === undefined) return;
    let from: number | null = null;
    let dragging = false;
    let last = { y: 0, time: 0 };
    let speed = 0;
    const start = (event: TouchEvent) => {
      if (dragging) back();
      dragging = false;
      const list = (event.target as Element).closest('.choices');
      const alone = event.touches.length === 1 && event.target !== sheet;
      from = alone && (list === null || list.scrollTop <= 0) ? event.touches[0]!.clientY : null;
      last = { y: from ?? 0, time: event.timeStamp };
      speed = 0;
    };
    const move = (event: TouchEvent) => {
      if (from === null) return;
      const y = event.touches[0]!.clientY;
      if (!dragging) {
        if (y === from) return;
        if (y < from) {
          from = null;
          return;
        }
        dragging = true;
      }
      event.preventDefault();
      speed = (y - last.y) / Math.max(1, event.timeStamp - last.time);
      last = { y, time: event.timeStamp };
      sheet.style.translate = `0 ${Math.max(0, y - from)}px`;
    };
    /** Let go: back to its place. */
    const back = () => {
      const { translate } = sheet.style;
      sheet.style.translate = '';
      sheet.animate([{ translate }, { translate: 'none' }], {
        duration: duration(motion.short),
        easing: 'cubic-bezier(0.22, 0.25, 0, 1)',
      });
    };
    const end = (event: TouchEvent) => {
      if (!dragging || from === null) return;
      dragging = false;
      const pulled = last.y - from;
      // A finger that rested before it let go does not fling.
      const flung = speed > FLING && event.timeStamp - last.time < 50;
      if (event.type === 'touchend' && (flung || pulled > sheet.offsetHeight * DISMISS_FRACTION)) {
        closeDialog(sheet);
        sheet.style.translate = '';
      } else back();
    };
    sheet.addEventListener('touchstart', start, { passive: true });
    sheet.addEventListener('touchmove', move, { passive: false });
    sheet.addEventListener('touchend', end);
    sheet.addEventListener('touchcancel', end);
    return () => {
      sheet.removeEventListener('touchstart', start);
      sheet.removeEventListener('touchmove', move);
      sheet.removeEventListener('touchend', end);
      sheet.removeEventListener('touchcancel', end);
    };
  });

  // A press anywhere else closes it, and so does the keyboard leaving it; Escape closes it wherever the keyboard is,
  // taken here, as the app's Back leaves an Escape that was handled.
  $effect(() => {
    if (!open) return;
    const away = (event: Event) => {
      const at = event.target as Node | null;
      if (at !== null && (menu?.contains(at) === true || button?.contains(at) === true)) return;
      open = false;
    };
    const escape = (event: KeyboardEvent) => {
      if (event.key !== 'Escape') return;
      event.preventDefault();
      event.stopPropagation();
      close();
    };
    document.addEventListener('pointerdown', away, true);
    document.addEventListener('focusin', away, true);
    document.addEventListener('keydown', escape, true);
    return () => {
      document.removeEventListener('pointerdown', away, true);
      document.removeEventListener('focusin', away, true);
      document.removeEventListener('keydown', escape, true);
    };
  });
</script>

<button
  bind:this={button}
  type="button"
  class={buttonClass}
  aria-label={buttonLabel}
  {title}
  aria-pressed={pressed}
  aria-haspopup={dialog ? 'dialog' : 'menu'}
  aria-expanded={dialog ? undefined : open}
  aria-controls={open ? `${id}-menu` : undefined}
  onclick={() => (open ? close() : show())}
  onkeydown={buttonKey}
>
  {@render children()}
</button>
{#if open}
  <div
    bind:this={menu}
    id="{id}-menu"
    class="menu"
    role="menu"
    tabindex="-1"
    popover="manual"
    aria-label={label}
    onkeydown={menuKey}
  >
    {#each entries as entry, i (i)}
      <button
        type="button"
        role={radio ? 'menuitemradio' : 'menuitem'}
        tabindex="-1"
        aria-checked={radio ? entry.checked === true : undefined}
        class:chosen={entry.checked === true}
        disabled={entry.disabled}
        onclick={() => run(entry)}
      >
        <span class="name">{entry.name}</span>
        {#if entry.count !== undefined}<span class="count">{entry.count}</span>{/if}
        {#if entry.checked === true}<span class="check"><Icon name="check" /></span>{/if}
      </button>
    {/each}
  </div>
{/if}
{#if sheet === true}
  <!-- A press on the dialog itself, not on its content, is on the scrim. -->
  <dialog
    bind:this={bottom}
    class="sheet"
    aria-labelledby="{id}-title"
    oncancel={(event) => {
      event.preventDefault();
      if (bottom !== undefined) closeDialog(bottom);
    }}
    onclick={(event) => {
      if (event.target === bottom) closeDialog(bottom);
    }}
    onkeydown={menuKey}
  >
    <div class="sheet-content">
      <div class="handle"></div>
      <h2 id="{id}-title">{label}</h2>
      <div class="choices" role="radiogroup" aria-labelledby="{id}-title">
        {#each entries as entry, i (i)}
          <button
            type="button"
            role="radio"
            aria-checked={entry.checked === true}
            tabindex={entry.checked === true ? 0 : -1}
            class:chosen={entry.checked === true}
            onclick={() => run(entry)}
          >
            <span class="name">{entry.name}</span>
            {#if entry.count !== undefined}<span class="count">{entry.count}</span>{/if}
            <span class="check">
              {#if entry.checked === true}<Icon name="check" />{/if}
            </span>
          </button>
        {/each}
      </div>
    </div>
  </dialog>
{/if}

<style>
  /* The ⋮'s surface (LibraryMenu.svelte, #207), placed by place() under its button. */
  .menu {
    position: fixed;
    inset: auto;
    margin: 0;
    box-sizing: border-box;
    min-width: 220px;
    width: max-content;
    max-width: calc(100vw - 20px);
    overflow-y: auto;
    padding: 8px 0;
    border: none;
    border-radius: 24px;
    background: var(--surface);
    color: var(--text);
    box-shadow: 0 10px 30px rgb(0 0 0 / 0.16);
    /* It grows from its button, fading in (W1, #214). */
    animation: menu-in var(--motion-quick) var(--ease-emphasized);
  }
  .menu:popover-open {
    display: grid;
    align-content: start;
  }
  @keyframes menu-in {
    from {
      opacity: 0;
      transform: scale(0.95);
    }
  }
  /* Less motion: it fades in where it stands. */
  @media (prefers-reduced-motion: reduce) {
    @keyframes menu-in {
      from {
        opacity: 0;
      }
    }
  }
  .menu:focus {
    outline: none;
  }
  [role='menuitem'],
  [role='menuitemradio'] {
    display: flex;
    align-items: center;
    gap: var(--space-m);
    min-height: 52px;
    padding: 0 22px;
    border: none;
    background: none;
    color: var(--text);
    font: inherit;
    font-size: 15px;
    text-align: start;
    white-space: nowrap;
    cursor: pointer;
  }
  .name {
    flex: 1;
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .count {
    color: var(--text-muted);
    font-size: var(--text-s);
  }
  .chosen {
    color: var(--accent);
    font-weight: 600;
  }
  .check {
    display: flex;
    color: var(--accent);
  }
  [role='menuitem']:hover:not(:disabled),
  [role='menuitemradio']:hover {
    background: color-mix(in srgb, currentColor 6%, transparent);
  }
  [role='menuitem']:focus-visible,
  [role='menuitemradio']:focus-visible {
    outline-offset: -2px;
    border-radius: 12px;
  }
  [role='menuitem']:disabled {
    color: var(--text-muted);
    opacity: 0.6;
    cursor: default;
  }
  @media (forced-colors: active) {
    .menu,
    .sheet {
      border: 1px solid;
    }
  }

  /* The phone's bottom sheet (ActionSheet.kt), over the dialogs' scrim (look.css). */
  .sheet {
    position: fixed;
    inset: auto 0 0;
    box-sizing: border-box;
    width: 100%;
    max-width: 640px;
    max-height: 100dvh;
    margin: 0 auto;
    padding: 0;
    border: none;
    border-radius: 26px 26px 0 0;
    background: var(--surface);
    color: var(--text);
  }
  .sheet[open] {
    display: block;
    /* It rises from the bottom edge over Medium (W1, #214). */
    animation: sheet-in var(--motion-medium) var(--ease-emphasized);
  }
  /* Closing (closeDialog()): its copy, where the sheet stood, drops back over Short, its scrim fading as fast. */
  .sheet:global(.leaving) {
    inset: auto;
    margin: 0;
    animation: sheet-in var(--motion-short) var(--ease-standard) reverse both;
  }
  .sheet:global(.leaving)::backdrop {
    animation-duration: var(--motion-short);
  }
  @keyframes sheet-in {
    from {
      transform: translateY(100%);
    }
  }
  /* Less motion: it fades in and out where it stands. */
  @media (prefers-reduced-motion: reduce) {
    @keyframes sheet-in {
      from {
        opacity: 0;
      }
    }
  }
  .sheet-content {
    display: grid;
    gap: 8px;
    padding: 28px;
    padding-bottom: calc(28px + env(safe-area-inset-bottom));
  }
  .handle {
    justify-self: center;
    width: 32px;
    height: 4px;
    border-radius: 2px;
    background: var(--text-muted);
  }
  .sheet h2 {
    font-size: 22px;
    font-weight: 600;
  }
  .choices {
    display: grid;
    max-height: max(112px, 100dvh - 200px);
    overflow-y: auto;
  }
  [role='radio'] {
    display: flex;
    align-items: center;
    gap: 12px;
    height: 56px;
    padding: 0 12px;
    border: none;
    border-radius: 16px;
    background: none;
    color: var(--text);
    font: inherit;
    font-size: 16px;
    text-align: start;
    white-space: nowrap;
    cursor: pointer;
  }
  [role='radio'] .count {
    font-size: 14px;
  }
  [role='radio'] .check {
    justify-content: center;
    width: 24px;
    height: 24px;
  }
  [role='radio']:hover {
    background: color-mix(in srgb, currentColor 6%, transparent);
  }
  [role='radio']:focus-visible {
    outline-offset: -2px;
  }
</style>
