import { mount, unmount } from 'svelte';
import { page } from 'vitest/browser';
import { afterEach, expect, test } from 'vitest';
import '../look.css';
import golden from '../lib/core/golden-library.json';
import type { Action, Snapshot } from '../lib/core/types';
import { titleText } from '../lib/format';
import { setLanguage, t } from '../lib/i18n';
import { orientation } from '../lib/orientation.svelte';
import Library, { keptLibrary } from './Library.svelte';

const snapshot = golden as Snapshot;
let shown: ReturnType<typeof mount> | null = null;

function render(sent: Action[], shownSnapshot: Snapshot = snapshot): HTMLElement {
  setLanguage('en');
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(Library, {
    target,
    props: {
      snapshot: shownSnapshot,
      send: (action: Action) => sent.push(action),
      onLibrary: () => {},
    },
  });
  return target;
}

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
});

test('renders every row of the golden snapshot', () => {
  const target = render([]);
  expect(target.querySelectorAll('.groups li')).toHaveLength(snapshot.rows.length);
  expect(target.textContent).toContain('Finished: 2 added');
});

test('a row tap selects it', () => {
  const sent: Action[] = [];
  const target = render(sent);
  target.querySelector<HTMLButtonElement>('.groups li button')?.click();
  expect(sent).toEqual([{ type: 'SelectScore', selection_id: snapshot.rows[0]!.selection_id }]);
});

test('an empty library says how to add scores', () => {
  const target = render([], { ...snapshot, rows: [] });
  expect(target.querySelectorAll('.groups li')).toHaveLength(0);
  expect(target.textContent).toContain('A little space for your scores');
  expect(target.textContent).toContain(
    'Open Library to add a ZIP file or a link with your scores.',
  );
});

/** A library of scores with these numbers, in two sections, as the core sends it. */
function sectioned(section_key: string, ...numbers: (string | null)[]): Snapshot {
  return {
    ...snapshot,
    section_key,
    rows: numbers.map((number, i) => ({
      ...snapshot.rows[0]!,
      selection_id: `s${i}`,
      note_key: `s${i}`,
      number,
    })),
    library_layout: {
      scrollbar_step: 10,
      sections: [
        { from: 101, to: 199, name: 'Adwent' },
        { from: 305, to: 399, name: 'Boże Narodzenie' },
        { from: 400, to: 499, name: 'Wielki Post' },
      ],
    },
  };
}

/** Each list of scores: the heading before it, null without one, and its scores' numbers. */
const groups = (target: HTMLElement) =>
  [...target.querySelectorAll('.groups ul')].map((list) => [
    list.previousElementSibling?.matches('h2') ? list.previousElementSibling.textContent : null,
    [...list.querySelectorAll('.byline')].map((line) => line.textContent?.split(' · ')[0]),
  ]);

test('All scores and a composer have a heading above each section with scores', () => {
  for (const key of ['all', 'composer:Bach']) {
    const target = render([], sectioned(key, '101', '199', '305'));
    expect(groups(target)).toEqual([
      ['Adwent', ['101', '199']],
      ['Boże Narodzenie', ['305']],
    ]);
  }
});

test('scores outside every section come last under Other', () => {
  const target = render([], sectioned('all', '120', '310', '7', '800', null));
  expect([...target.querySelectorAll('.groups h2')].map((h) => h.textContent)).toEqual([
    'Adwent',
    'Boże Narodzenie',
    'Other',
  ]);
  expect(target.querySelectorAll('.groups ul:last-of-type li')).toHaveLength(3);
  expect(target.querySelectorAll('.groups li')).toHaveLength(5);
});

test('no score in a section, no headings', () => {
  const target = render([], sectioned('all', '7', null));
  expect(target.querySelectorAll('.groups h2')).toHaveLength(0);
  expect(target.querySelectorAll('.groups ul')).toHaveLength(1);
});

test('a list not sorted by number has no headings', () => {
  const target = render([], sectioned('recent', '310', '120'));
  expect(target.querySelectorAll('.groups h2')).toHaveLength(0);
  expect(target.querySelectorAll('.groups li')).toHaveLength(2);
});

/** A search's hits can show here for a moment, in their own order. */
test('a section met twice still has one heading', () => {
  const target = render([], sectioned('all', '120', '310', '130'));
  expect(groups(target)).toEqual([
    ['Adwent', ['120', '130']],
    ['Boże Narodzenie', ['310']],
  ]);
});

test('a section tap selects it, and the empty section says why', () => {
  const sent: Action[] = [];
  const target = render(sent, { ...snapshot, section_key: 'favorites', rows: [] });
  const nav = target.querySelector('nav')!;
  expect(
    [...nav.querySelectorAll('button')].map((b) => b.querySelector('.long')?.textContent),
  ).toEqual(['All scores', 'Recent', 'Favorites', 'Sets']);
  expect(nav.querySelector('[aria-current="page"] .long')?.textContent).toBe('Favorites');
  expect(target.textContent).toContain('No favorites yet');
  nav.querySelectorAll('button')[3]!.click();
  expect(sent).toEqual([{ type: 'SelectSection', key: 'sets' }]);
});

test('the sets section lists the sets and makes a new one', () => {
  const sent: Action[] = [];
  const card = {
    id: 'a',
    name: 'Advent',
    date: '2026-12-24',
    count: 3,
    pieces: 3,
    notes: 0,
    edited: { type: 'Today' } as const,
    previews: [],
    has_drawings: false,
  };
  const target = render(sent, {
    ...snapshot,
    section_key: 'sets',
    title: { type: 'Sets' },
    set_cards: [card],
  });
  expect(target.textContent).toContain('Advent');
  expect(target.textContent).toContain('3 pieces');
  expect(target.textContent).toContain('Edited today');
  [...target.querySelectorAll('button')].find((b) => b.textContent?.includes('New set'))!.click();
  target.querySelector<HTMLButtonElement>('.cards .open')!.click();
  expect(sent).toEqual([{ type: 'NewSet' }, { type: 'OpenSet', set_id: 'a' }]);
});

test('an open set shows its pieces and notes, and its tools', () => {
  const sent: Action[] = [];
  const row = { ...snapshot.rows[0]!, item_id: 'i1', selection_id: 'sel1' };
  const target = render(sent, {
    ...snapshot,
    section_key: 'set:a',
    title: { type: 'Set', name: 'Advent' },
    set_notes: 'Sunday, 9:30',
    set_entries: [
      { type: 'Piece', row },
      { type: 'Note', position: 1, item_id: 'i2', text: 'Psalm from the board' },
    ],
  });
  expect(target.textContent).toContain('Sunday, 9:30');
  expect(target.textContent).toContain('Psalm from the board');
  const button = (name: string) =>
    [...target.querySelectorAll('button')].find((b) => b.textContent?.trim() === name)!;
  button('Add').click();
  button('Reorder').click();
  target.querySelector<HTMLButtonElement>('[aria-label="Back to sets"]')!.click();
  expect(sent).toEqual([
    { type: 'OpenAddPicker' },
    { type: 'ReorderStarted' },
    { type: 'SelectSection', key: 'sets' },
  ]);
});

test('reorder mode moves an entry', () => {
  const sent: Action[] = [];
  const row = { ...snapshot.rows[0]!, item_id: 'i1', title: 'Kyrie' };
  const target = render(sent, {
    ...snapshot,
    section_key: 'set:a',
    title: { type: 'Set', name: 'Advent' },
    reordering: true,
    set_entries: [
      { type: 'Piece', row },
      { type: 'Note', position: 1, item_id: 'i2', text: 'Psalm' },
    ],
  });
  target.querySelector<HTMLButtonElement>('[aria-label="Move Kyrie down"]')!.click();
  expect(target.querySelector<HTMLButtonElement>('[aria-label="Move Kyrie up"]')!.disabled).toBe(
    true,
  );
  expect(sent).toEqual([{ type: 'MoveSetItem', item_id: 'i1', delta: 1 }]);
});

/** A wide window (the sidebar shows), with the sidebar collapsed or not per orientation. */
function withSidebar(portrait: boolean, landscape: boolean): Snapshot {
  return {
    ...snapshot,
    selection: null,
    layout: {
      ...snapshot.layout,
      sidebar_collapsed_portrait: portrait,
      sidebar_collapsed_landscape: landscape,
    },
  };
}

test('a wide landscape window folds the sidebar with its toggle', async () => {
  await page.viewport(1400, 900);
  // The window's resize event reaches the orientation store after the viewport changes.
  await expect.poll(() => orientation.portrait).toBe(false);
  const sent: Action[] = [];
  const target = render(sent, withSidebar(true, false));
  const toggle = target.querySelector<HTMLButtonElement>(
    `button[aria-label="${t('library_hide_sidebar')}"]`,
  );
  expect(toggle?.getAttribute('aria-expanded')).toBe('true');
  expect(target.querySelector('nav.sidebar.rail')).toBeNull();
  toggle?.click();
  expect(sent).toEqual([{ type: 'SetSidebarCollapsed', portrait: false, collapsed: true }]);
});

test('a collapsed sidebar is a rail with the show toggle', async () => {
  await page.viewport(1400, 900);
  await expect.poll(() => orientation.portrait).toBe(false);
  const sent: Action[] = [];
  const target = render(sent, withSidebar(false, true));
  expect(target.querySelector('nav.sidebar.rail')).not.toBeNull();
  const first = target.querySelector('nav.sidebar .section');
  expect(first?.getAttribute('aria-label')).toBe(titleText(snapshot.sections[0]!.title));
  const show = target.querySelector<HTMLButtonElement>(
    `button[aria-label="${t('library_show_sidebar')}"]`,
  );
  expect(show?.getAttribute('aria-expanded')).toBe('false');
  show?.click();
  expect(sent).toEqual([{ type: 'SetSidebarCollapsed', portrait: false, collapsed: false }]);
});

test('a portrait wide window follows the portrait setting', async () => {
  await page.viewport(1400, 900);
  await expect.poll(() => orientation.portrait).toBe(false);
  const sent: Action[] = [];
  const target = render(sent, withSidebar(true, false));
  expect(target.querySelector('nav.sidebar.rail')).toBeNull();
  await page.viewport(1000, 1400);
  await expect.poll(() => target.querySelector('nav.sidebar.rail')).not.toBeNull();
  target
    .querySelector<HTMLButtonElement>(`button[aria-label="${t('library_show_sidebar')}"]`)
    ?.click();
  expect(sent).toEqual([{ type: 'SetSidebarCollapsed', portrait: true, collapsed: false }]);
});

test('a phone window names each section in the bottom bar', async () => {
  await page.viewport(390, 844);
  render([]);
  const bar = page.getByRole('navigation', { name: t('web_sections') });
  await expect.element(bar.getByRole('button', { name: t('nav_all') })).toBeInTheDocument();
  for (const section of snapshot.sections.slice(1)) {
    await expect
      .element(bar.getByRole('button', { name: titleText(section.title) }))
      .toBeInTheDocument();
  }
  await page.viewport(1400, 900);
});

/** [count] scores, numbered from 1, in All scores. */
function many(count: number, overrides: Partial<Snapshot> = {}): Snapshot {
  return {
    ...snapshot,
    rows: Array.from({ length: count }, (_, i) => ({
      ...snapshot.rows[0]!,
      selection_id: `m${i}`,
      note_key: `m${i}`,
      number: String(i + 1),
      title: `Score ${i + 1}`,
    })),
    ...overrides,
  };
}

/** How tall the first tile's page is for its width. */
function pageAspect(target: HTMLElement): number {
  const box = target.querySelector('.groups li .thumb')!.getBoundingClientRect();
  return box.height / box.width;
}

test('relaxed_draws_whole_pages', async () => {
  await page.viewport(1440, 900);
  const normal = render([], many(4, { layout: { ...snapshot.layout, library_view: 'Grid' } }));
  // Normal: the top half of the page.
  expect(pageAspect(normal)).toBeCloseTo(0.65, 1);
  void unmount(shown!);
  document.body.replaceChildren();
  const relaxed = render([], many(4, { layout: { ...snapshot.layout, library_view: 'Relaxed' } }));
  // Relaxed: the whole page.
  expect(pageAspect(relaxed)).toBeCloseTo(1.3, 1);
});

test('click_shows_details_pane_at_1440', async () => {
  await page.viewport(1440, 900);
  const sent: Action[] = [];
  const shownLibrary = many(6);
  const row = shownLibrary.rows[2]!;
  const target = render(sent, shownLibrary);
  const tile = target.querySelector<HTMLButtonElement>(
    `[data-selection-id="${row.selection_id}"]`,
  )!;
  tile.click();
  // The second click of a double: decided at the library's root, for the score the first one chose.
  tile.dispatchEvent(new MouseEvent('click', { bubbles: true, detail: 2 }));
  expect(sent).toEqual([
    { type: 'SelectScore', selection_id: row.selection_id },
    {
      type: 'OpenPdf',
      relative_path: row.relative_path,
      note_key: row.note_key,
      item_id: row.item_id,
    },
  ]);
  void unmount(shown!);
  document.body.replaceChildren();
  const selected = render([], {
    ...shownLibrary,
    selection: { row, previous: null, next: null, position: null },
  });
  const pane = selected.querySelector<HTMLElement>('aside.pane')!;
  expect(pane.querySelector('section.details h2')?.textContent).toBe(row.title);
  // Beside the list, at the right edge of the window once it slid in, and no sheet.
  await expect.poll(() => Math.round(pane.getBoundingClientRect().right)).toBe(1440);
  const list = selected.querySelector('main.list')!.getBoundingClientRect();
  expect(pane.getBoundingClientRect().left).toBeGreaterThanOrEqual(list.right);
  expect(selected.querySelector('.sheet')).toBeNull();
  // At 1440 the sidebar stays open beside the pane.
  expect(selected.querySelector('nav.sidebar.rail')).toBeNull();
});

test('details_is_sheet_at_800', async () => {
  await page.viewport(800, 900);
  const shownLibrary = many(6);
  const row = shownLibrary.rows[0]!;
  const sent: Action[] = [];
  const target = render(sent, {
    ...shownLibrary,
    selection: { row, previous: null, next: null, position: null },
  });
  expect(target.querySelector('aside.pane')).toBeNull();
  const sheet = target.querySelector<HTMLElement>('.sheet')!;
  expect(sheet.querySelector('section.details h2')?.textContent).toBe(row.title);
  // At most 640 wide, centred, at the foot of the window once it slid up.
  await expect.poll(() => Math.round(sheet.getBoundingClientRect().bottom)).toBe(900);
  const box = sheet.getBoundingClientRect();
  expect(box.width).toBeLessThanOrEqual(640);
  expect(Math.round(box.left)).toBe(Math.round(800 - box.right));
  // The scrim closes it.
  target.querySelector<HTMLElement>('.scrim')!.click();
  expect(sent).toEqual([{ type: 'ClearSelection' }]);
  await page.viewport(1440, 900);
});

/** The library at [width] × [height] with its third score chosen. */
async function chosenAt(width: number, height: number): Promise<HTMLElement> {
  await page.viewport(width, height);
  await expect.poll(() => orientation.portrait).toBe(height > width);
  const shownLibrary = many(6);
  const row = shownLibrary.rows[2]!;
  return render([], {
    ...shownLibrary,
    selection: { row, previous: null, next: null, position: null },
  });
}

test('details_is_sheet_in_wide_portrait', async () => {
  // #211: a portrait window never has the side pane, however wide; the sidebar stays.
  const target = await chosenAt(960, 1500);
  expect(target.querySelector('aside.pane')).toBeNull();
  expect(target.querySelector('.sheet section.details h2')).not.toBeNull();
  expect(target.querySelector('.library.split')).toBeNull();
  expect(target.querySelector('nav.sidebar')).not.toBeNull();
  await page.viewport(1440, 900);
});

test('the sidebar is out of reach while the portrait sheet is open (#211)', async () => {
  // The scrim takes the pointer; the keyboard must not reach the sidebar under it either, as the narrow bottom bar.
  const target = await chosenAt(960, 1500);
  const sidebar = target.querySelector<HTMLElement>('nav.sidebar')!;
  expect(sidebar.closest('[inert]')).not.toBeNull();
  await page.viewport(1440, 900);
});

test('the sidebar stays in reach beside the landscape pane (#211)', async () => {
  const target = await chosenAt(1500, 960);
  expect(target.querySelector('nav.sidebar')!.closest('[inert]')).toBeNull();
  await page.viewport(1440, 900);
});

test('details_pane_stays_in_wide_landscape', async () => {
  const target = await chosenAt(1500, 960);
  expect(target.querySelector('aside.pane section.details h2')).not.toBeNull();
  expect(target.querySelector('.sheet')).toBeNull();
  await page.viewport(1440, 900);
});

test('large_title_moves_into_bar_on_scroll', async () => {
  await page.viewport(1440, 900);
  const target = render([], many(200, { layout: { ...snapshot.layout, library_view: 'List' } }));
  const bar = target.querySelector<HTMLElement>('header.top')!;
  const title = bar.querySelector<HTMLElement>('.bar-title')!;
  expect(title.textContent).toBe(t('section_all'));
  await expect.poll(() => bar.classList.contains('titled')).toBe(false);
  window.scrollTo(0, 600);
  await expect.poll(() => bar.classList.contains('titled')).toBe(true);
  // The bar stays at the top of the window.
  expect(Math.round(bar.getBoundingClientRect().top)).toBe(0);
  window.scrollTo(0, 0);
  await expect.poll(() => bar.classList.contains('titled')).toBe(false);
});

test('the library stays under Search, Settings and an open score, as it was when it was last shown', () => {
  const library = snapshot;
  expect(keptLibrary(null, library)).toBe(library);
  const searching: Snapshot = { ...snapshot, screen: { type: 'Search' }, rows: [] };
  expect(keptLibrary(library, searching)).toBe(library);
  expect(keptLibrary(library, { ...snapshot, screen: { type: 'Settings' } })).toBe(library);
  expect(keptLibrary(library, { ...snapshot, screen: { type: 'Licenses' } })).toBe(library);
  const reading = { ...snapshot, viewer: {} as Snapshot['viewer'] };
  expect(keptLibrary(library, reading)).toBe(library);
  const back = { ...snapshot };
  expect(keptLibrary(library, back)).toBe(back);
});

test('without a library there is none to keep', () => {
  expect(keptLibrary(snapshot, { ...snapshot, screen: { type: 'Loading' } })).toBeNull();
  const setup: Snapshot = {
    ...snapshot,
    screen: { type: 'Setup', setup: { type: 'Unconfigured' } },
  };
  expect(keptLibrary(snapshot, setup)).toBeNull();
});
