import { flushSync, mount, unmount } from 'svelte';
import { afterEach, expect, test } from 'vitest';
import type { LibraryView, SetCard } from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
import SetCards from './SetCards.svelte';

let shown: ReturnType<typeof mount> | null = null;

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
});

const card = (id: string, previews: (string | null)[], count = previews.length): SetCard => ({
  id,
  name: id,
  date: '2026-03-29',
  count,
  edited: { type: 'Today' },
  previews,
  has_drawings: false,
});

const CARDS = [card('Palm', [null, null, null]), card('Wedding', [null]), card('Empty', [], 0)];

function render(view: LibraryView): HTMLElement {
  setLanguage('en');
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(SetCards, {
    target,
    props: { cards: CARDS, sort: 'Edited', view, send: () => {} },
  });
  flushSync();
  return target;
}

const numbers = (target: HTMLElement, name: string) =>
  [...target.querySelectorAll('li')]
    .find((li) => li.querySelector('.name')?.textContent === name)!
    .querySelectorAll('.page-number');

test('Relaxed shows each set as a big card with its first three pages, numbered in set order (#190)', () => {
  const target = render('Relaxed');
  expect(target.querySelector('ul.cards.relaxed')).not.toBeNull();
  expect([...numbers(target, 'Palm')].map((n) => n.textContent)).toEqual(['1', '2', '3']);
  expect([...numbers(target, 'Wedding')].map((n) => n.textContent)).toEqual(['1']);
  // An empty set keeps its blank page, with no number.
  expect(numbers(target, 'Empty')).toHaveLength(0);
  const empty = [...target.querySelectorAll('li')].find((li) => li.textContent?.includes('Empty'))!;
  expect(empty.querySelector('.thumb.empty')).not.toBeNull();
  expect(target.textContent).toContain('Edited today');
});

test('Normal keeps the folder cards, without numbers', () => {
  const target = render('Grid');
  expect(target.querySelector('ul.cards.relaxed')).toBeNull();
  expect(target.querySelectorAll('.page-number')).toHaveLength(0);
});
