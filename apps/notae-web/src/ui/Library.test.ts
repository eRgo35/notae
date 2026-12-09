import { mount, unmount } from 'svelte';
import { afterEach, expect, test } from 'vitest';
import golden from '../lib/core/golden-library.json';
import type { Action, Snapshot } from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
import Library from './Library.svelte';

const snapshot = golden as Snapshot;
let shown: ReturnType<typeof mount> | null = null;

function render(sent: Action[]): HTMLElement {
  setLanguage('en');
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(Library, {
    target,
    props: { snapshot, send: (action: Action) => sent.push(action), onLibrary: () => {} },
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
