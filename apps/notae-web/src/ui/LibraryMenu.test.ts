import { flushSync, mount, unmount } from 'svelte';
import { afterEach, expect, test, vi } from 'vitest';
import golden from '../lib/core/golden-library.json';
import type { Action, SetCard, SetEntry, Snapshot } from '../lib/core/types';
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
  pieces: 2,
  notes: 0,
  edited: { type: 'Today' },
  previews: [],
  has_drawings: false,
  archived: false,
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
  const expected: Record<string, string[]> = {
    all: ['Select', 'View', 'Sort', 'Settings'],
    'composer:Mozart': ['Select', 'View', 'Sort', 'Settings'],
    // Recent keeps the order of opening: nothing to sort.
    recent: ['Select', 'View', 'Settings'],
    favorites: ['Select', 'View', 'Sort', 'Settings'],
    sets: ['View', 'Sort', 'Export sets', 'Settings'],
  };
  for (const [key, names] of Object.entries(expected)) {
    const shownMenu = show(section(key));
    click(shownMenu.more()!);
    expect(shownMenu.names(), key).toEqual(names);
    void unmount(shown!);
    shown = null;
    vi.restoreAllMocks();
    document.body.replaceChildren();
  }
});

test('more_menu_items_per_screen: beside the side panel, no Settings', () => {
  const { more, names } = show(section('all'), true);
  click(more()!);
  expect(names()).toEqual(['Select', 'View', 'Sort']);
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
  expect(sets.names()).toEqual(['View', 'Sort', 'Export sets']);
});

test('the narrow top bar has the ⋮ in place of the Settings button, in an open set too (#239)', () => {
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
  expect(open.more()).not.toBeNull();
  expect(open.target.querySelector('header button[aria-label="Settings"]')).toBeNull();
  click(open.more()!);
  expect(open.names()).toContain('Settings');
});

test('an open set has a ⋮ in every layout: View, a divider, then Edit, Sort and Delete (#228, #242)', () => {
  for (const wide of [false, true]) {
    const { target, sent, more, names, item } = show(
      { ...section('set:set-1'), title: { type: 'Set', name: 'Advent' }, set_entries: [] },
      wide,
    );
    click(more()!);
    expect(names(), String(wide)).toEqual([
      'View',
      ...(wide ? [] : ['Settings']),
      'Edit set',
      'Sort by number',
      'Sort by title',
      'Archive',
      'Delete set',
    ]);
    // The divider stands between the library's items and the set's, and nowhere else.
    const menu = target.querySelector('[role="menu"]')!;
    const separators = [...menu.children].filter((child) => child.tagName === 'HR');
    expect(separators).toHaveLength(1);
    expect(separators[0]!.nextElementSibling?.textContent?.trim()).toBe('Edit set');
    click(item('Edit set'));
    click(more()!);
    click(item('Delete set'));
    expect(sent).toEqual([
      { type: 'EditSet', set_id: 'set-1' },
      { type: 'DeleteSet', set_id: 'set-1' },
    ]);
    void unmount(shown!);
    shown = null;
    vi.restoreAllMocks();
    document.body.replaceChildren();
  }
});

/** The open second menu's heading and its choices, the chosen one after a slash. */
function submenu(target: HTMLElement): { heading: string; choices: string[] } {
  const menu = target.querySelector('[role="menu"]')!;
  return {
    heading: menu.querySelector('.heading')?.textContent?.trim() ?? '',
    choices: [...menu.querySelectorAll<HTMLElement>('[role="menuitemradio"]')].map(
      (choice) =>
        (choice.textContent?.trim() ?? '') +
        (choice.getAttribute('aria-checked') === 'true' ? '/✓' : ''),
    ),
  };
}

const choice = (target: HTMLElement, name: string) =>
  [...target.querySelectorAll<HTMLElement>('[role="menuitemradio"]')].find(
    (each) => each.textContent?.trim() === name,
  )!;

test('View in the ⋮ opens the View menu, the current one ticked, and closes on a choice', () => {
  const { target, sent, more, item } = show(section('recent'));
  click(more()!);
  click(item('View'));
  expect(submenu(target)).toEqual({
    heading: 'View',
    choices: ['Compact', 'Normal/✓', 'Relaxed'],
  });
  expect(choice(target, 'Normal').querySelector('.check')).not.toBeNull();
  click(choice(target, 'Relaxed'));
  expect(sent).toEqual([{ type: 'SetLibraryView', view: 'Relaxed' }]);
  expect(target.querySelector('[role="menu"]')).toBeNull();
  expect(target.querySelector('dialog[open]')).toBeNull();
});

test("Sort in the ⋮ offers the scores' sorts, and on Sets the sets'", () => {
  const scores = show(section('favorites'));
  click(scores.more()!);
  click(scores.item('Sort'));
  expect(submenu(scores.target)).toEqual({ heading: 'Sort', choices: ['Number/✓', 'Title'] });
  click(choice(scores.target, 'Title'));
  expect(scores.sent).toEqual([{ type: 'SetScoreSort', sort: 'Title' }]);
  expect(scores.target.querySelector('[role="menu"]')).toBeNull();
  void unmount(shown!);
  shown = null;
  vi.restoreAllMocks();
  document.body.replaceChildren();
  const sets = show(section('sets'));
  click(sets.more()!);
  click(sets.item('Sort'));
  expect(submenu(sets.target)).toEqual({
    heading: 'Sort',
    choices: ['Last edited/✓', 'Name', 'Date', 'Own order'],
  });
  click(choice(sets.target, 'Name'));
  expect(sets.sent).toEqual([{ type: 'SetSetsSort', sort: 'Name' }]);
});

test('the sorts are only in the ⋮: no sort chip under the title, on scores or on Sets', () => {
  for (const key of ['all', 'favorites', 'sets']) {
    const { target } = show(section(key));
    expect(target.querySelector('button[aria-label^="Sort by"]'), key).toBeNull();
    void unmount(shown!);
    shown = null;
    vi.restoreAllMocks();
    document.body.replaceChildren();
  }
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
  expect(document.activeElement).toBe(items()[3]);
  key(document.activeElement!, 'ArrowDown');
  expect(document.activeElement).toBe(items()[0]);
  key(document.activeElement!, 'ArrowUp');
  expect(document.activeElement).toBe(items()[3]);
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
  expect(items().length).toBe(4);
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

test('the ⋮ of an open set sorts it, with two entries or more (#242)', () => {
  const piece = (item_id: string): SetEntry => ({
    type: 'Note',
    item_id,
    text: item_id,
    position: 1,
  });
  const set = { ...section('set:set-1'), title: { type: 'Set', name: 'Advent' } } as const;
  const one = show({ ...set, set_entries: [piece('a')] });
  click(one.more()!);
  expect(one.item('Sort by number').disabled).toBe(true);
  expect(one.item('Sort by title').disabled).toBe(true);
  void unmount(shown!);
  shown = null;
  vi.restoreAllMocks();
  document.body.replaceChildren();
  const two = show({ ...set, set_entries: [piece('a'), piece('b')] });
  click(two.more()!);
  click(two.item('Sort by number'));
  click(two.more()!);
  click(two.item('Sort by title'));
  expect(two.sent).toEqual([
    { type: 'SortSet', set_id: 'set-1', by: 'Number' },
    { type: 'SortSet', set_id: 'set-1', by: 'Title' },
  ]);
});
