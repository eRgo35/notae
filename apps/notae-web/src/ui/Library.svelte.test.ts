import { flushSync, mount, unmount } from 'svelte';
import { afterEach, expect, test } from 'vitest';
import golden from '../lib/core/golden-library.json';
import type { Snapshot } from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
import Library from './Library.svelte';

const snapshot = golden as Snapshot;
let shown: ReturnType<typeof mount> | null = null;

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
});

/** The section [section_key] with [count] scores, without the library's sections. */
const section = (section_key: string, count: number): Snapshot => ({
  ...snapshot,
  section_key,
  library_layout: null,
  rows: Array.from({ length: count }, (_, i) => ({
    ...snapshot.rows[0]!,
    selection_id: `s${i}`,
    note_key: `s${i}`,
    number: String(i + 1),
  })),
});

function show(first: Snapshot) {
  setLanguage('en');
  const target = document.body.appendChild(document.createElement('div'));
  const props = $state({ snapshot: first, send: () => {}, onLibrary: () => {} });
  shown = mount(Library, { target, props });
  flushSync();
  const drawn = () => target.querySelectorAll('.groups li').length;
  return { props, drawn };
}

const nextTask = (ms = 0) => new Promise((resolve) => setTimeout(resolve, ms));

test('a long section draws its first scores at once and the rest a part per task', async () => {
  const { drawn } = show(section('all', 500));
  expect(drawn()).toBeGreaterThan(0);
  expect(drawn()).toBeLessThan(500);
  const first = drawn();
  await nextTask();
  flushSync();
  expect(drawn()).toBeGreaterThan(first);
  await nextTask(100);
  flushSync();
  expect(drawn()).toBe(500);
});

test('back in a long section it is drawn in parts again; a new snapshot of it is not', async () => {
  const { props, drawn } = show(section('all', 500));
  await nextTask(100);
  flushSync();
  expect(drawn()).toBe(500);
  props.snapshot = section('all', 500);
  flushSync();
  expect(drawn()).toBe(500);
  props.snapshot = section('recent', 0);
  flushSync();
  await nextTask(20);
  props.snapshot = section('all', 500);
  flushSync();
  expect(drawn()).toBeLessThan(500);
  await nextTask(100);
  flushSync();
  expect(drawn()).toBe(500);
});
