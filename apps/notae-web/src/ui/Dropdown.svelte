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
  import { flushSync, type Snippet } from 'svelte';
  import { MediaQuery } from 'svelte/reactivity';
  import Icon from './Icon.svelte';

  let {
    label,
    entries,
    buttonLabel,
    buttonClass,
    title,
    pressed,
    compact,
    children,
  }: {
    /** The menu's name, for screen readers. */
    label: string;
    entries: Entry[];
    buttonLabel: string;
    buttonClass: string;
    title?: string;
    pressed?: boolean;
    /** Opens this instead of the menu in a window under 600 px wide: the phone's dialog. */
    compact?: () => void;
    /** The button's content. */
    children: Snippet;
  } = $props();

  /** The window's end edges the menu keeps from. */
  const EDGE = 10;

  const id = $props.id();
  const wide = new MediaQuery('(min-width: 600px)');
  const dialog = $derived(compact !== undefined && !wide.current);
  const radio = $derived(entries.some((entry) => entry.checked !== undefined));
  let open = $state(false);
  let button = $state<HTMLButtonElement>();
  let menu = $state<HTMLElement>();

  const enabled = (): HTMLElement[] => [
    ...(menu?.querySelectorAll<HTMLElement>('[role^="menuitem"]:not(:disabled)') ?? []),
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
      compact?.();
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

  /** A row's action, once the menu is closed. */
  function run(entry: Entry): void {
    close();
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
    else if (event.key === 'Tab') open = false;
  }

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
    .menu {
      border: 1px solid;
    }
  }
</style>
