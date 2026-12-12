import { mount, unmount } from 'svelte';
import { afterEach, expect, test } from 'vitest';
import golden from '../lib/core/golden-library.json';
import type { Action, Snapshot } from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
import Library from './Library.svelte';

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
  expect(target.querySelectorAll('li')).toHaveLength(snapshot.rows.length);
  expect(target.textContent).toContain('Finished: 2 added');
});

test('a row tap selects it', () => {
  const sent: Action[] = [];
  const target = render(sent);
  target.querySelector<HTMLButtonElement>('li button')?.click();
  expect(sent).toEqual([{ type: 'SelectScore', selection_id: snapshot.rows[0]!.selection_id }]);
});

test('an empty library says how to add scores', () => {
  const target = render([], { ...snapshot, rows: [] });
  expect(target.querySelectorAll('li')).toHaveLength(0);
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
  [...target.querySelectorAll('ul')].map((list) => [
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
  expect([...target.querySelectorAll('h2')].map((h) => h.textContent)).toEqual([
    'Adwent',
    'Boże Narodzenie',
    'Other',
  ]);
  expect(target.querySelectorAll('ul:last-of-type li')).toHaveLength(3);
  expect(target.querySelectorAll('li')).toHaveLength(5);
});

test('no score in a section, no headings', () => {
  const target = render([], sectioned('all', '7', null));
  expect(target.querySelectorAll('h2')).toHaveLength(0);
  expect(target.querySelectorAll('ul')).toHaveLength(1);
});

test('a list not sorted by number has no headings', () => {
  const target = render([], sectioned('recent', '310', '120'));
  expect(target.querySelectorAll('h2')).toHaveLength(0);
  expect(target.querySelectorAll('li')).toHaveLength(2);
});

/** A search's hits can show here for a moment, in their own order. */
test('a section met twice still has one heading', () => {
  const target = render([], sectioned('all', '120', '310', '130'));
  expect(groups(target)).toEqual([
    ['Adwent', ['120', '130']],
    ['Boże Narodzenie', ['310']],
  ]);
});
