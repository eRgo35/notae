import { flushSync, mount, unmount } from 'svelte';
import { afterEach, expect, test, vi } from 'vitest';
import golden from '../lib/core/golden-library.json';
import type { Action, SetCard, Snapshot } from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
import Library from './Library.svelte';

const snapshot = golden as Snapshot;
let shown: ReturnType<typeof mount> | null = null;

afterEach(() => {
  vi.restoreAllMocks();
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
});

const advent: SetCard = {
  id: 'set-1',
  name: 'Advent',
  date: null,
  count: 2,
  edited: { type: 'Today' },
  previews: [],
  has_drawings: false,
};

/** The section [section_key] with four scores and the set Advent, in the Normal layout. */
const section = (section_key: string): Snapshot => ({
  ...snapshot,
  section_key,
  library_layout: null,
  selection: null,
  set_cards: [advent],
  layout: { ...snapshot.layout, library_view: 'Grid' },
  rows: Array.from({ length: 4 }, (_, i) => ({
    ...snapshot.rows[0]!,
    selection_id: `s${i}`,
    note_key: `k${i}`,
    number: String(i + 1),
    title: `Score ${i}`,
  })),
});

/** A window as wide as [wide] says: with the side panel (960 px and more) or without. */
function windowOf(wide: boolean): void {
  vi.spyOn(window, 'matchMedia').mockImplementation(
    (query: string) =>
      ({
        matches: query.includes('min-width') ? wide : false,
        media: query,
        addEventListener: () => {},
        removeEventListener: () => {},
      }) as unknown as MediaQueryList,
  );
}

function show(first: Snapshot, wide = false) {
  windowOf(wide);
  setLanguage('en');
  const sent: Action[] = [];
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(Library, {
    target,
    props: { snapshot: first, send: (action: Action) => sent.push(action), onLibrary: () => {} },
  });
  flushSync();
  const more = () => target.querySelector<HTMLButtonElement>('button[aria-label="More options"]');
  const items = () => [
    ...target.querySelectorAll<HTMLButtonElement>('[role="menu"] [role="menuitem"]'),
  ];
  /** Each item's name, and its value after a slash. */
  const names = () =>
    items().map((item) =>
      [...item.querySelectorAll('span')].map((span) => span.textContent?.trim()).join('/'),
    );
  const item = (name: string) =>
    items().find((each) => each.querySelector('span')?.textContent?.trim() === name)!;
  const count = () => target.querySelector('.selection-count')?.textContent?.trim() ?? null;
  const tile = (i: number) => target.querySelector<HTMLElement>(`[data-selection-id="s${i}"]`)!;
  return { target, sent, more, items, names, item, count, tile };
}

const click = (element: HTMLElement) => {
  element.click();
  flushSync();
};

const key = (element: Element, name: string) => {
  const event = new KeyboardEvent('keydown', { key: name, bubbles: true, cancelable: true });
  element.dispatchEvent(event);
  flushSync();
  return event;
};

test('more_menu_items_per_screen: a narrow window', () => {
  for (const key of ['all', 'composer:Mozart', 'recent', 'favorites']) {
    const { more, names } = show(section(key));
    click(more()!);
    expect(names(), key).toEqual(['Select', 'Layout/Normal', 'Settings']);
    void unmount(shown!);
    shown = null;
    vi.restoreAllMocks();
    document.body.replaceChildren();
  }
  const { more, names } = show(section('sets'));
  click(more()!);
  expect(names()).toEqual(['Layout/Normal', 'Export sets', 'Settings']);
});

test('more_menu_items_per_screen: beside the side panel, no Settings', () => {
  const { more, names } = show(section('all'), true);
  click(more()!);
  expect(names()).toEqual(['Select', 'Layout/Normal']);
  void unmount(shown!);
  shown = null;
  vi.restoreAllMocks();
  document.body.replaceChildren();
  const empty = show({ ...section('recent'), rows: [] }, true);
  click(empty.more()!);
  // No scores to pick: Select is there, greyed.
  expect(empty.item('Select').disabled).toBe(true);
  void unmount(shown!);
  shown = null;
  vi.restoreAllMocks();
  document.body.replaceChildren();
  const sets = show(section('sets'), true);
  click(sets.more()!);
  expect(sets.names()).toEqual(['Layout/Normal', 'Export sets']);
});

test('the narrow top bar has the ⋮ in place of the Settings button; an open set keeps it', () => {
  const { target, more } = show(section('all'));
  expect(more()).not.toBeNull();
  expect(target.querySelector('header button[aria-label="Settings"]')).toBeNull();
  void unmount(shown!);
  shown = null;
  vi.restoreAllMocks();
  document.body.replaceChildren();
  const open = show({
    ...section('set:set-1'),
    title: { type: 'Set', name: 'Advent' },
    set_entries: [],
  });
  expect(open.more()).toBeNull();
  expect(open.target.querySelector('header button[aria-label="Settings"]')).not.toBeNull();
});

test('Layout in the ⋮ opens the layout choice', () => {
  const { target, sent, more, item } = show(section('recent'));
  click(more()!);
  click(item('Layout'));
  const dialog = target.querySelector<HTMLDialogElement>('dialog[open]')!;
  expect(dialog.querySelector('h2')?.textContent).toBe('Layout');
  const radios = [...dialog.querySelectorAll('label')];
  expect(radios.map((label) => label.textContent?.trim())).toEqual([
    'Compact',
    'Normal',
    'Relaxed',
  ]);
  expect(radios[1]!.querySelector('input')!.checked).toBe(true);
  click(radios[2]!.querySelector('input')!);
  expect(sent).toEqual([{ type: 'SetLibraryView', view: 'Relaxed' }]);
  expect(target.querySelector('dialog[open]')).toBeNull();
});

test('Settings and Export sets in the ⋮ go to the core', () => {
  const { sent, more, item } = show(section('sets'));
  click(more()!);
  click(item('Export sets'));
  click(more()!);
  click(item('Settings'));
  expect(sent).toEqual([{ type: 'ExportSets' }, { type: 'OpenSettings' }]);
});

test('select_with_nothing_picked: Select starts picking with none, Back leaves it', () => {
  const { target, more, item, count, tile } = show(section('all'));
  click(more()!);
  click(item('Select'));
  expect(count()).toBe('0 selected');
  expect(tile(0).getAttribute('aria-pressed')).toBe('false');
  expect(target.querySelector('[role="checkbox"]')?.textContent?.trim()).toBe('All');
  const actions = [...target.querySelectorAll<HTMLButtonElement>('[role="toolbar"] button')];
  expect(actions.length).toBeGreaterThan(0);
  expect(actions.every((action) => action.disabled)).toBe(true);
  // The keyboard is in the picking, on All.
  expect(document.activeElement?.textContent?.trim()).toBe('All');

  // A tap picks; putting the last one back keeps the picking, as it started with none.
  click(tile(1));
  expect(count()).toBe('1 selected');
  expect(actions[0]!.disabled).toBe(false);
  click(tile(1));
  expect(count()).toBe('0 selected');
  // All picks every score; All again picks none, and the picking stays.
  const all = target.querySelector<HTMLElement>('[role="checkbox"]')!;
  click(all);
  expect(count()).toBe('4 selected');
  click(all);
  expect(count()).toBe('0 selected');

  expect((shown as unknown as { back(): boolean }).back()).toBe(true);
  flushSync();
  expect(count()).toBeNull();
  expect(tile(0).hasAttribute('aria-pressed')).toBe(false);
  expect((shown as unknown as { back(): boolean }).back()).toBe(false);
});

test('an action of the bar ends a picking Select started', () => {
  const { sent, more, item, count, tile, target } = show(section('all'));
  click(more()!);
  click(item('Select'));
  click(tile(2));
  const share = [...target.querySelectorAll<HTMLButtonElement>('[role="toolbar"] button')].find(
    (button) => button.textContent?.trim() === 'Share',
  )!;
  click(share);
  expect(count()).toBeNull();
  expect(sent).toContainEqual({ type: 'ShareScores', note_keys: ['k2'] });
});

test('more_menu_keyboard: arrows move, Escape closes and gives the keyboard back', () => {
  const { more, items } = show(section('all'));
  const button = more()!;
  expect(button.getAttribute('aria-haspopup')).toBe('menu');
  expect(button.getAttribute('aria-expanded')).toBe('false');
  button.focus();
  key(button, 'ArrowDown');
  expect(button.getAttribute('aria-expanded')).toBe('true');
  expect(document.activeElement).toBe(items()[0]);
  key(document.activeElement!, 'ArrowDown');
  expect(document.activeElement).toBe(items()[1]);
  key(document.activeElement!, 'End');
  expect(document.activeElement).toBe(items()[2]);
  key(document.activeElement!, 'ArrowDown');
  expect(document.activeElement).toBe(items()[0]);
  key(document.activeElement!, 'ArrowUp');
  expect(document.activeElement).toBe(items()[2]);
  const escape = key(document.activeElement!, 'Escape');
  // The app's Back leaves an Escape the menu took.
  expect(escape.defaultPrevented).toBe(true);
  expect(items()).toEqual([]);
  expect(button.getAttribute('aria-expanded')).toBe('false');
  expect(document.activeElement).toBe(button);
});

test('a press outside the menu closes it', () => {
  const { target, more, items } = show(section('all'));
  click(more()!);
  expect(items().length).toBe(3);
  target
    .querySelector('h1')!
    .dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, isPrimary: true }));
  flushSync();
  expect(items()).toEqual([]);
});

test('Escape closes the menu even when the keyboard has not reached it', () => {
  const { more, items } = show(section('all'));
  const button = more()!;
  button.click();
  expect(items().length).toBeGreaterThan(0);
  // A screen still sliding in can keep the focus off the menu's items.
  (document.activeElement as HTMLElement | null)?.blur();
  const escape = key(document.body, 'Escape');
  expect(escape.defaultPrevented).toBe(true);
  expect(items()).toEqual([]);
  expect(button.getAttribute('aria-expanded')).toBe('false');
});
