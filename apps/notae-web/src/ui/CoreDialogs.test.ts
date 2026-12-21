import { flushSync, mount, unmount } from 'svelte';
import { afterEach, expect, test } from 'vitest';
import golden from '../lib/core/golden-library.json';
import type { Action, Snapshot } from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
import CoreDialogs from './CoreDialogs.svelte';

const snapshot = golden as Snapshot;
let shown: ReturnType<typeof mount> | null = null;

function render(sent: Action[], shownSnapshot: Snapshot): HTMLElement {
  setLanguage('en');
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(CoreDialogs, {
    target,
    props: { snapshot: shownSnapshot, send: (action: Action) => sent.push(action) },
  });
  flushSync();
  return target;
}

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
});

const button = (name: string) =>
  [...document.querySelectorAll('dialog[open] button')].find(
    (b) => b.textContent?.trim() === name,
  ) as HTMLButtonElement;

test('the set dialog saves its fields, and says what is wrong', () => {
  const sent: Action[] = [];
  render(sent, {
    ...snapshot,
    set_dialog: { set_id: null, name: '', date: null, notes: null, error: 'EmptyName' },
  });
  expect(document.querySelector('dialog[open] h2')?.textContent).toBe('New set');
  expect(document.body.textContent).toContain('Name is required');
  const name = document.querySelector<HTMLInputElement>('input[name=name]')!;
  name.value = 'Advent';
  document.querySelector<HTMLInputElement>('input[name=date]')!.value = '2026-12-24';
  button('Save set').click();
  button('Cancel').click();
  expect(sent).toEqual([
    { type: 'SaveSetDialog', name: 'Advent', date: '2026-12-24', notes: null },
    { type: 'CancelSetDialog' },
  ]);
});

test('Add to set toggles a set and makes a new one', () => {
  const sent: Action[] = [];
  render(sent, {
    ...snapshot,
    add_to_set: {
      note_key: 'k',
      title: 'Kyrie',
      choices: [
        {
          id: 'a',
          name: 'Advent',
          date: null,
          count: 3,
          pieces: 2,
          notes: 1,
          checked: true,
          previews: [],
        },
      ],
    },
  });
  expect(document.querySelector('dialog[open] h2')?.textContent).toBe('Add to set');
  expect(document.querySelector('dialog[open]')?.textContent).toContain('Kyrie');
  expect(document.body.textContent).toContain('No date · 2 pieces · 1 note');
  document.querySelector<HTMLInputElement>('dialog[open] input[type=checkbox]')!.click();
  button('New set').click();
  expect(sent).toEqual([
    { type: 'ToggleSetMembership', set_id: 'a', note_key: 'k' },
    { type: 'AddToSetNewSet' },
  ]);
});

test('a shared set that exists offers Replace and Keep both', () => {
  const sent: Action[] = [];
  render(sent, {
    ...snapshot,
    import_confirmation: {
      sets: 1,
      replaced: ['Advent'],
      shared: {
        name: 'Advent',
        matched: 2,
        unmatched: [{ number: '7', title: 'Gaude' }],
        exists: true,
      },
    },
  });
  expect(document.querySelector('dialog[open] h2')?.textContent).toBe('Import “Advent”?');
  expect(document.body.textContent).toContain('2 of 3 scores matched');
  expect(document.body.textContent).toContain('Gaude');
  button('Replace').click();
  button('Keep both').click();
  expect(sent).toEqual([{ type: 'ImportConfirmed' }, { type: 'ImportKeepBoth' }]);
});

test('an export file asks before it replaces sets', () => {
  const sent: Action[] = [];
  render(sent, {
    ...snapshot,
    import_confirmation: { sets: 2, replaced: ['Advent'], shared: null },
  });
  expect(document.querySelector('dialog[open] h2')?.textContent).toBe('Import 2 sets?');
  expect(document.body.textContent).toContain('These sets will be replaced: Advent');
  button('Import').click();
  expect(sent).toEqual([{ type: 'ImportConfirmed' }]);
});
