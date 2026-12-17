<script lang="ts">
  // The ⋮ (More options) next to search (#186, #187), as One UI's app bar has it: text items, a value at the end of
  // its row. On a list of scores Select (picking with none picked yet) and Layout; among the sets Layout and Export
  // sets; Settings too where the window has no side panel with it. Layout opens the choice of Compact, Normal and
  // Relaxed. The menu opens from the keyboard as from a tap: arrows move through it, Escape gives the keyboard back.
  import { flushSync } from 'svelte';
  import type { Action, LibraryView, Snapshot } from '../lib/core/types';
  import { t } from '../lib/i18n';
  import type { StringKey } from '../lib/strings.gen';
  import Icon from './Icon.svelte';

  let {
    snapshot,
    send,
    settings,
    onSelect,
    onExport,
  }: {
    snapshot: Snapshot;
    send: (action: Action) => void;
    /** Settings is in the menu: the window has no side panel with it. */
    settings: boolean;
    /** Starts picking with none picked; undefined where nothing can be picked (the sets). */
    onSelect?: () => void;
    /** Exports the sets; undefined away from them. */
    onExport?: () => void;
  } = $props();

  /** Compact is the list; Normal the grid of half pages; Relaxed the grid of whole pages. */
  const LAYOUTS: [LibraryView, StringKey][] = [
    ['List', 'layout_compact'],
    ['Grid', 'layout_normal'],
    ['Relaxed', 'layout_relaxed'],
  ];
  const view = $derived(snapshot.layout.library_view);

  type Item = { name: string; value?: string; disabled?: boolean; run: () => void };

  const items = $derived.by(() => {
    const list: Item[] = [];
    if (onSelect !== undefined) {
      const select = onSelect;
      list.push({ name: t('selection_select'), disabled: snapshot.rows.length === 0, run: select });
    }
    list.push({
      name: t('library_layout'),
      value: t(LAYOUTS.find(([layout]) => layout === view)![1]),
      run: () => layouts?.showModal(),
    });
    if (onExport !== undefined) list.push({ name: t('settings_export'), run: onExport });
    if (settings)
      list.push({ name: t('screen_settings'), run: () => send({ type: 'OpenSettings' }) });
    return list;
  });

  const id = $props.id();
  let open = $state(false);
  let button = $state<HTMLButtonElement>();
  let menu = $state<HTMLElement>();
  let layouts = $state<HTMLDialogElement>();

  const enabled = (): HTMLElement[] => [
    ...(menu?.querySelectorAll<HTMLElement>('[role="menuitem"]:not(:disabled)') ?? []),
  ];

  /** Opens the menu with the keyboard on its first item, or its last. */
  function show(at: 'first' | 'last' = 'first'): void {
    open = true;
    flushSync();
    const all = enabled();
    (at === 'first' ? all[0] : all.at(-1))?.focus();
  }

  /** Closes the menu; the keyboard goes back to the ⋮. */
  function close(): void {
    open = false;
    button?.focus();
  }

  /** An item's action, once the menu is closed: what it opens gives the keyboard back to the ⋮. */
  function run(item: Item): void {
    close();
    item.run();
  }

  function buttonKey(event: KeyboardEvent): void {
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

  // A press anywhere else closes it, and so does the keyboard leaving it.
  $effect(() => {
    if (!open) return;
    const away = (event: Event) => {
      const at = event.target as Node | null;
      if (at !== null && (menu?.contains(at) === true || button?.contains(at) === true)) return;
      open = false;
    };
    // Escape closes it wherever the keyboard is, as a screen still sliding in can keep the focus off its items. Taken
    // here: the app's Back leaves an Escape that was handled.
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

<div class="more">
  <button
    bind:this={button}
    type="button"
    class="icon"
    aria-label={t('more_options')}
    aria-haspopup="menu"
    aria-expanded={open}
    aria-controls={open ? `${id}-menu` : undefined}
    onclick={() => (open ? close() : show())}
    onkeydown={buttonKey}
  >
    <Icon name="more" />
  </button>
  {#if open}
    <div
      bind:this={menu}
      id="{id}-menu"
      class="menu"
      role="menu"
      tabindex="-1"
      aria-label={t('more_options')}
      onkeydown={menuKey}
    >
      {#each items as item (item.name)}
        <button
          type="button"
          role="menuitem"
          tabindex="-1"
          disabled={item.disabled}
          onclick={() => run(item)}
        >
          <span>{item.name}</span>
          {#if item.value !== undefined}<span class="value">{item.value}</span>{/if}
        </button>
      {/each}
    </div>
  {/if}
</div>

<dialog bind:this={layouts} aria-labelledby="{id}-layout">
  <h2 id="{id}-layout">{t('library_layout')}</h2>
  <div class="choices" role="radiogroup" aria-labelledby="{id}-layout">
    {#each LAYOUTS as [layout, name] (layout)}
      <label>
        <input
          type="radio"
          name="{id}-layout"
          checked={layout === view}
          onchange={() => {
            layouts?.close();
            send({ type: 'SetLibraryView', view: layout });
          }}
        />
        <span>{t(name)}</span>
      </label>
    {/each}
  </div>
  <div class="actions">
    <button type="button" class="text" onclick={() => layouts?.close()}>{t('dismiss')}</button>
  </div>
</dialog>

<style>
  .more {
    position: relative;
    flex: none;
  }
  /* One UI's popup: a rounded surface under the ⋮, its end edge at the ⋮'s, one line of text per item. */
  .menu {
    position: absolute;
    inset-block-start: calc(100% + var(--space-xs));
    inset-inline-end: 0;
    z-index: 2;
    display: grid;
    min-width: 200px;
    max-width: min(320px, calc(100vw - 2 * var(--space-m)));
    padding: var(--space-s) 0;
    border-radius: 22px;
    background: var(--surface);
    box-shadow:
      0 2px 6px rgb(0 0 0 / 0.12),
      0 8px 24px rgb(0 0 0 / 0.14);
    transform-origin: top right;
    animation: menu-in var(--motion-short) var(--ease-standard);
  }
  @keyframes menu-in {
    from {
      opacity: 0;
      transform: scale(0.92);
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
  [role='menuitem'] {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: var(--space-l);
    min-height: 48px;
    padding: 0 var(--space-l);
    border: none;
    background: none;
    color: var(--text);
    font: inherit;
    text-align: start;
    white-space: nowrap;
    cursor: pointer;
  }
  [role='menuitem']:hover:not(:disabled) {
    background: color-mix(in srgb, currentColor 6%, transparent);
  }
  [role='menuitem']:focus-visible {
    outline-offset: -2px;
    border-radius: 12px;
  }
  [role='menuitem']:disabled {
    color: var(--text-muted);
    opacity: 0.6;
    cursor: default;
  }
  .value {
    color: var(--accent);
  }
  @media (forced-colors: active) {
    .menu {
      border: 1px solid;
    }
  }
  .choices {
    display: grid;
    max-height: 60dvh;
    overflow: auto;
  }
  label {
    display: flex;
    align-items: center;
    gap: var(--space-m);
    min-height: 48px;
    cursor: pointer;
  }
</style>
