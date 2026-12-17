import { flushSync, mount, unmount } from 'svelte';
import { afterEach, expect, test } from 'vitest';
import golden from '../lib/core/golden-library.json';
import type { Action, Snapshot } from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
import FilterRow from './FilterRow.svelte';

const snapshot = golden as Snapshot;
let shown: ReturnType<typeof mount> | null = null;

const sectioned: Snapshot = {
  ...snapshot,
  library_layout: {
    scrollbar_step: 10,
    sections: [
      { from: 1, to: 99, name: 'Adwent' },
      { from: 100, to: 199, name: 'Pieśni' },
    ],
  },
  library_section: 1,
};

function render(sent: Action[], shownSnapshot: Snapshot = sectioned): HTMLElement {
  setLanguage('en');
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(FilterRow, {
    target,
    props: { snapshot: shownSnapshot, send: (action: Action) => sent.push(action) },
  });
  // The dialog is bound once the mount's effects ran.
  flushSync();
  return target;
}

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
});

const byLabel = (target: HTMLElement, label: string) =>
  target.querySelector<HTMLButtonElement>(`button[aria-label="${label}"]`)!;

/** Opens the chooser behind [label] and picks [choice] in it. */
function choose(target: HTMLElement, label: string, choice: string): void {
  byLabel(target, label).click();
  flushSync();
  const dialog = target.querySelector<HTMLDialogElement>('dialog[open]')!;
  const radio = [...dialog.querySelectorAll('label')].find(
    (l) => l.querySelector('span')?.textContent === choice,
  )!;
  radio.querySelector('input')!.click();
  flushSync();
}

test('filter_row_dispatches_section_and_sort', () => {
  const sent: Action[] = [];
  const target = render(sent);
  choose(target, 'Choose section, Pieśni', 'Adwent');
  choose(target, 'Choose section, Pieśni', 'All sections');
  choose(target, 'Sort by, Number', 'Title');
  expect(sent).toEqual([
    { type: 'SelectLibrarySection', index: 0 },
    { type: 'SelectLibrarySection', index: null },
    { type: 'SetScoreSort', sort: 'Title' },
  ]);
  expect(target.querySelector('dialog[open]')).toBeNull();
  // Each goes to the Worker, which takes only what can be posted.
  expect(() => structuredClone(sent)).not.toThrow();
});

test('no_layout_button_in_filter_row: a library without sections has no section chip; Recent has no filters', () => {
  const plain = render([], snapshot);
  expect(plain.querySelector('button[aria-label^="Choose section"]')).toBeNull();
  expect(plain.querySelector('button[aria-label^="Sort by"]')).not.toBeNull();
  void unmount(shown!);
  document.body.replaceChildren();
  const recent = render([], { ...sectioned, section_key: 'recent' });
  expect(recent.querySelectorAll('button')).toHaveLength(0);
  expect(recent.querySelector('.filters')).toBeNull();
});

test('no_layout_button_in_filter_row: All scores keeps sections, sort and no layout', () => {
  const target = render([]);
  expect([...target.querySelectorAll('button')].map((b) => b.getAttribute('aria-label'))).toEqual([
    'Choose section, Pieśni',
    'Sort by, Number',
  ]);
});
