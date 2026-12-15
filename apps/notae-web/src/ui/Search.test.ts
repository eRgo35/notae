import { flushSync, mount, unmount } from 'svelte';
import { afterEach, expect, test } from 'vitest';
import golden from '../lib/core/golden-library.json';
import type { Action, Snapshot } from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
import Search from './Search.svelte';

const snapshot: Snapshot = { ...(golden as Snapshot), screen: { type: 'Search' }, rows: [] };
let shown: ReturnType<typeof mount> | null = null;

function render(sent: Action[]): HTMLInputElement {
  setLanguage('en');
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(Search, { target, props: { snapshot, send: (action) => sent.push(action) } });
  flushSync(); // its effects run, as they do before anyone can type
  const field = target.querySelector('input');
  if (field === null) throw new Error('no field');
  return field;
}

function type(field: HTMLInputElement, value: string): void {
  field.value = value;
  field.dispatchEvent(new Event('input', { bubbles: true }));
}

const wait = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));
const searches = (sent: Action[]) => sent.filter((action) => action.type === 'SearchChanged');

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
});

test('search_is_debounced: quick keys send one search, for the last text', async () => {
  const sent: Action[] = [];
  const field = render(sent);
  for (const text of ['a', 'ad', 'ado', 'ador']) {
    type(field, text);
    await wait(20);
  }
  expect(searches(sent)).toEqual([]);
  await wait(250);
  expect(searches(sent)).toEqual([{ type: 'SearchChanged', query: 'ador' }]);
});

test('Clear search sends at once and drops the waiting keys', async () => {
  const sent: Action[] = [];
  const field = render(sent);
  type(field, 'ado');
  flushSync();
  document.querySelector<HTMLButtonElement>('button[aria-label="Clear search"]')?.click();
  expect(searches(sent)).toEqual([{ type: 'SearchChanged', query: '' }]);
  await wait(250);
  expect(searches(sent)).toEqual([{ type: 'SearchChanged', query: '' }]);
});

test('keys still waiting when Search closes are not sent', async () => {
  const sent: Action[] = [];
  const field = render(sent);
  type(field, 'ado');
  if (shown !== null) void unmount(shown);
  shown = null;
  await wait(250);
  expect(searches(sent)).toEqual([]);
});
