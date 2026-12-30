import { flushSync, mount, unmount } from 'svelte';
import { afterEach, expect, test, vi } from 'vitest';
import type { Action, LibraryView, SetCard } from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
import SetCards from './SetCards.svelte';

let shown: ReturnType<typeof mount> | null = null;

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
});

const card = (id: string, previews: (string | null)[], notes = 0): SetCard => ({
  id,
  name: id,
  date: '2026-03-29',
  count: previews.length + notes,
  pieces: previews.length,
  notes,
  edited: { type: 'Today' },
  previews,
  has_drawings: false,
  archived: false,
});

const CARDS = [
  card('Palm', [null, null, null]),
  card('Wedding', [null]),
  card('Empty', []),
  card('Notes', [], 2),
  card('Mixed', [null, null], 1),
];

/** A window 600 px wide or more ([wide]), where the set's ⋮ drops a menu down, or a phone's, where it is a sheet. */
function windowOf(wide: boolean): void {
  vi.spyOn(window, 'matchMedia').mockImplementation(
    (query: string) =>
      ({
        matches: query.includes('min-width') ? wide : !wide,
        media: query,
        addEventListener: () => {},
        removeEventListener: () => {},
      }) as unknown as MediaQueryList,
  );
}

function render(
  view: LibraryView,
  wide = true,
  send: (action: Action) => void = () => {},
): HTMLElement {
  windowOf(wide);
  setLanguage('en');
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(SetCards, {
    target,
    props: { cards: CARDS, view, send },
  });
  flushSync();
  return target;
}

const pages = (target: HTMLElement, name: string) =>
  [...target.querySelectorAll('li')]
    .find((li) => li.querySelector('.name')?.textContent === name)!
    .querySelectorAll('.previews > .thumb:not(.empty)');

test('Relaxed shows each set as a big card with its first three pages, unnumbered (#190, #210)', () => {
  const target = render('Relaxed');
  expect(target.querySelector('ul.cards.relaxed')).not.toBeNull();
  expect(pages(target, 'Palm')).toHaveLength(3);
  expect(pages(target, 'Wedding')).toHaveLength(1);
  expect(target.querySelectorAll('.page-number')).toHaveLength(0);
  // An empty set keeps its blank page.
  expect(pages(target, 'Empty')).toHaveLength(0);
  const empty = [...target.querySelectorAll('li')].find((li) => li.textContent?.includes('Empty'))!;
  expect(empty.querySelector('.thumb.empty')).not.toBeNull();
  expect(target.textContent).toContain('Edited today');
});

test('Normal keeps the folder cards, without numbers', () => {
  const target = render('Grid');
  expect(target.querySelector('ul.cards.relaxed')).toBeNull();
  expect(target.querySelectorAll('.page-number')).toHaveLength(0);
});

const detail = (target: HTMLElement, name: string) =>
  [...target.querySelectorAll('li')]
    .find((li) => li.querySelector('.name')?.textContent === name)!
    .querySelector('.open .small')!.textContent;

test('a card counts pieces and notes apart, as the set header does (#227)', () => {
  const target = render('Grid');
  expect(detail(target, 'Palm')).toBe('Mar 29, 2026 · 3 pieces');
  expect(detail(target, 'Wedding')).toBe('Mar 29, 2026 · 1 piece');
  expect(detail(target, 'Notes')).toBe('Mar 29, 2026 · 2 notes');
  expect(detail(target, 'Mixed')).toBe('Mar 29, 2026 · 2 pieces · 1 note');
  expect(detail(target, 'Empty')).toBe('Mar 29, 2026');
  expect(target.textContent).not.toContain('items');
});

const more = (target: HTMLElement, name: string) =>
  target.querySelector<HTMLButtonElement>(`button[aria-label="More actions for ${name}"]`)!;

test("a set's ⋮ drops a menu down at it in a wide window, as the other ⋮ menus do (#226)", () => {
  const sent: Action[] = [];
  const target = render('Grid', true, (action) => sent.push(action));
  more(target, 'Palm').click();
  flushSync();
  expect(document.querySelector('dialog[open]')).toBeNull();
  const menu = target.querySelector<HTMLElement>('[role="menu"]')!;
  expect(menu.matches(':popover-open')).toBe(true);
  expect(
    [...menu.querySelectorAll('[role="menuitem"]')].map((item) => item.textContent?.trim()),
  ).toEqual(['Edit set', 'Share', 'Archive', 'Delete set']);
  menu.querySelectorAll<HTMLElement>('[role="menuitem"]')[3]!.click();
  flushSync();
  expect(sent).toEqual([{ type: 'DeleteSet', set_id: 'Palm' }]);
  expect(target.querySelector('[role="menu"]')).toBeNull();
});

test('Share in the menu leads to the share choice (#226)', () => {
  const target = render('Grid', true);
  more(target, 'Palm').click();
  flushSync();
  target.querySelectorAll<HTMLElement>('[role="menuitem"]')[1]!.click();
  flushSync();
  expect(document.body.textContent).toContain('Share set with notes');
});

test("a set's ⋮ stays a sheet in a phone window (#226)", () => {
  const target = render('Grid', false);
  more(target, 'Palm').click();
  flushSync();
  expect(target.querySelector('[role="menu"]')).toBeNull();
  expect(document.querySelector('dialog[open]')).not.toBeNull();
});

/** Three sets and two archived ones. */
const SPLIT = ['A', 'B', 'C', 'X', 'Y'].map((id) => ({
  ...card(id, []),
  archived: id === 'X' || id === 'Y',
}));

function split(sent: Action[], archiveCollapsed = false): HTMLElement {
  windowOf(true);
  setLanguage('en');
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(SetCards, {
    target,
    props: { cards: SPLIT, archiveCollapsed, send: (action: Action) => sent.push(action) },
  });
  flushSync();
  return target;
}

const names = (list: Element) =>
  [...list.querySelectorAll('.name')].map((name) => name.textContent);

function drag(from: HTMLElement, to: HTMLElement): void {
  const [a, b] = [from.getBoundingClientRect(), to.getBoundingClientRect()];
  const at = (type: string, box: DOMRect) =>
    from.querySelector('.open')!.dispatchEvent(
      new PointerEvent(type, {
        pointerId: 1,
        pointerType: 'mouse',
        isPrimary: true,
        clientX: box.left + box.width / 2,
        clientY: box.top + box.height / 2,
        bubbles: true,
        cancelable: true,
      }),
    );
  at('pointerdown', a);
  at('pointermove', b);
  at('pointerup', b);
  from.querySelector<HTMLElement>('.open')!.click();
  flushSync();
}

test('a card dragged onto another takes its place and opens nothing, an archived one among its own', () => {
  const sent: Action[] = [];
  const target = split(sent);
  const [sets, archive] = [...target.querySelectorAll('ul')];
  expect([names(sets!), names(archive!)]).toEqual([
    ['A', 'B', 'C'],
    ['X', 'Y'],
  ]);
  drag(sets!.children[0] as HTMLElement, sets!.children[2] as HTMLElement);
  drag(archive!.children[1] as HTMLElement, archive!.children[0] as HTMLElement);
  expect(sent).toEqual([
    { type: 'MoveSetTo', set_id: 'A', index: 2 },
    { type: 'MoveSetTo', set_id: 'Y', index: 0 },
  ]);
});

test("the archive's heading folds it, and a folded one shows only its heading", () => {
  const sent: Action[] = [];
  let heading = split(sent).querySelector<HTMLElement>('.archive')!;
  expect(heading.getAttribute('aria-expanded')).toBe('true');
  heading.click();
  expect(sent).toEqual([{ type: 'SetSetsArchiveCollapsed', collapsed: true }]);
  void unmount(shown!);
  document.body.replaceChildren();
  const target = split(sent, true);
  heading = target.querySelector<HTMLElement>('.archive')!;
  expect(heading.getAttribute('aria-expanded')).toBe('false');
  expect(target.querySelectorAll('ul')).toHaveLength(1);
});
