import { mount, unmount } from 'svelte';
import { page } from 'vitest/browser';
import { afterEach, expect, test } from 'vitest';
import '../look.css';
import golden from '../lib/core/golden-library.json';
import type { Action, SetCard, Snapshot } from '../lib/core/types';
import { setLanguage, t } from '../lib/i18n';
import Sidebar from './Sidebar.svelte';

const snapshot = golden as Snapshot;
let shown: ReturnType<typeof mount> | null = null;

const card = (id: string, name: string): SetCard => ({
  id,
  name,
  date: null,
  count: 2,
  pieces: 2,
  notes: 0,
  edited: { type: 'Today' },
  previews: [],
  has_drawings: false,
  archived: false,
});

const withSets: Snapshot = {
  ...snapshot,
  set_cards: [card('a', 'Advent'), card('b', 'Lent')],
};

function render(sent: Action[], props: { rail: boolean; shown?: Snapshot }): HTMLElement {
  setLanguage('en');
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(Sidebar, {
    target,
    props: {
      snapshot: props.shown ?? withSets,
      send: (action: Action) => sent.push(action),
      rail: props.rail,
      onToggle: () => sent.push({ type: 'Rescan' }),
    },
  });
  return target;
}

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
});

test('sidebar_lists_sections_counts_sets_settings', async () => {
  await page.viewport(1440, 900);
  const sent: Action[] = [];
  const target = render(sent, { rail: false });
  const nav = target.querySelector('nav')!;
  // The head shows the name as Notæ (#204); it is decoration, so a screen reader skips it.
  const brand = nav.querySelector('.brand')!;
  expect(brand.textContent).toBe('Notæ');
  expect(brand.getAttribute('aria-hidden')).toBe('true');
  const sections = [...nav.querySelectorAll<HTMLButtonElement>('.section')];
  expect(
    sections.map((b) => [
      b.querySelector('.label')?.textContent,
      b.querySelector('.count')?.textContent,
    ]),
  ).toEqual([
    ['All scores', '2'],
    ['Recent', '0'],
    ['Favorites', '0'],
    ['Sets', '0'],
  ]);
  expect(nav.querySelector('[aria-current="page"] .label')?.textContent).toBe('All scores');
  const sets = [...nav.querySelectorAll<HTMLButtonElement>('.set')];
  expect(sets.map((b) => b.textContent?.trim())).toEqual(['Advent', 'Lent']);
  sections[1]!.click();
  sets[1]!.click();
  nav.querySelector<HTMLButtonElement>(`button[aria-label="${t('screen_settings')}"]`)!.click();
  nav
    .querySelector<HTMLButtonElement>(`button[aria-label="${t('library_hide_sidebar')}"]`)!
    .click();
  expect(sent).toEqual([
    { type: 'SelectSection', key: 'recent' },
    { type: 'OpenSet', set_id: 'b' },
    { type: 'OpenSettings' },
    { type: 'Rescan' },
  ]);
});

test('an open set is the current one in the sidebar', async () => {
  await page.viewport(1440, 900);
  const target = render([], { rail: false, shown: { ...withSets, section_key: 'set:b' } });
  expect(target.querySelector('[aria-current="page"]')?.textContent?.trim()).toBe('Lent');
});

test('sidebar_folds_to_rail_with_transform_only', async () => {
  await page.viewport(1440, 900);
  const open = render([], { rail: false });
  const width = open.querySelector('nav')!.getBoundingClientRect().width;
  const style = getComputedStyle(open.querySelector('.panel')!);
  expect(style.transitionProperty).toBe('transform');
  expect(style.transitionDuration).toBe('0.22s');
  expect(style.transform).toBe('none');
  void unmount(shown!);
  document.body.replaceChildren();
  const target = render([], { rail: true });
  const nav = target.querySelector<HTMLElement>('nav')!;
  // The layer keeps its size and moves; nothing that is laid out is animated.
  expect(nav.getBoundingClientRect().width).toBe(width);
  expect(getComputedStyle(nav.querySelector('.panel')!).transform).toBe(
    'matrix(1, 0, 0, 1, -160, 0)',
  );
  for (const element of nav.querySelectorAll<HTMLElement>('*'))
    expect(getComputedStyle(element).transitionProperty).not.toMatch(/width|height|left|grid/);
  // Each section stays a named button in the rail.
  const first = nav.querySelector<HTMLButtonElement>('.section')!;
  expect(first.getAttribute('aria-label')).toBe('All scores');
  expect(nav.querySelector(`button[aria-label="${t('library_show_sidebar')}"]`)).not.toBeNull();
});
