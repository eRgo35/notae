import { flushSync, mount, unmount } from 'svelte';
import { page } from 'vitest/browser';
import { afterEach, expect, test, vi } from 'vitest';
import golden from '../lib/core/golden-library.json';
import type { Action, SetEntry, Snapshot } from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
import { orientation } from '../lib/orientation.svelte';
import Library from './Library.svelte';

const snapshot = golden as Snapshot;
let shown: ReturnType<typeof mount> | null = null;

afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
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
  const props = $state({
    snapshot: first,
    send: (() => {}) as (action: Action) => void,
    onLibrary: () => {},
  });
  shown = mount(Library, { target, props });
  flushSync();
  const drawn = () => target.querySelectorAll('.groups li').length;
  return { props, drawn };
}

/**
 * A long section draws a part per task (a `setTimeout`). The tests step those tasks with fake timers rather than wait
 * real time: under load a part can take longer than any fixed wait (#216).
 */
function partsByHand() {
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
}
/** Runs the next part's task, then lets the section draw it. */
function nextPart() {
  vi.advanceTimersToNextTimer();
  flushSync();
}
/** Runs every part's task until the section is drawn whole (a bounded number, not forever). */
function allParts() {
  for (let i = 0; i < 100 && vi.getTimerCount() > 0; i++) nextPart();
}

test('a long section draws its first scores at once and the rest a part per task', () => {
  partsByHand();
  const { drawn } = show(section('all', 500));
  expect(drawn()).toBeGreaterThan(0);
  expect(drawn()).toBeLessThan(500);
  const first = drawn();
  nextPart();
  expect(drawn()).toBeGreaterThan(first);
  allParts();
  expect(drawn()).toBe(500);
});

test('back in a long section it is drawn in parts again; a new snapshot of it is not', () => {
  partsByHand();
  const { props, drawn } = show(section('all', 500));
  allParts();
  expect(drawn()).toBe(500);
  props.snapshot = section('all', 500);
  flushSync();
  expect(drawn()).toBe(500);
  props.snapshot = section('recent', 0);
  flushSync();
  allParts();
  props.snapshot = section('all', 500);
  flushSync();
  expect(drawn()).toBeLessThan(500);
  allParts();
  expect(drawn()).toBe(500);
});

test('a selected score past the first part comes into view once it is drawn', () => {
  partsByHand();
  const long = section('all', 500);
  const row = long.rows[400]!;
  const scrolled: string[] = [];
  vi.spyOn(Element.prototype, 'scrollIntoView').mockImplementation(function (this: Element) {
    scrolled.push(this.getAttribute('data-selection-id') ?? '');
  });
  show({ ...long, selection: { row, previous: null, next: null, position: null } });
  allParts();
  expect(scrolled).toEqual(['s400']);
});

test('picks whose scores are gone (a rescan, a sync) are dropped, not revived', () => {
  const all = section('all', 4);
  const { props } = show(all);
  const tile = (id: string) => document.querySelector<HTMLElement>(`[data-selection-id="${id}"]`)!;
  tile('s1').dispatchEvent(new MouseEvent('click', { bubbles: true, ctrlKey: true }));
  flushSync();
  const count = () => document.querySelector('.selection-count')?.textContent?.trim() ?? null;
  expect(count()).toBe('1 selected');
  props.snapshot = { ...all, rows: all.rows.filter((row) => row.selection_id !== 's1') };
  flushSync();
  expect(count()).toBeNull();
  props.snapshot = all;
  flushSync();
  expect(count()).toBeNull();
  // The next pick starts afresh.
  tile('s2').dispatchEvent(new MouseEvent('click', { bubbles: true, ctrlKey: true }));
  flushSync();
  expect(count()).toBe('1 selected');
});

test('set rows glide to their new places when the set changes order', () => {
  const piece = (i: number): SetEntry => ({
    type: 'Piece',
    row: { ...snapshot.rows[0]!, selection_id: `p${i}`, item_id: `item-${i}`, title: `Piece ${i}` },
  });
  const inSet = (order: number[]): Snapshot => ({
    ...snapshot,
    section_key: 'set:x',
    title: { type: 'Set', name: 'X' },
    selection: null,
    set_entries: order.map(piece),
  });
  const { props } = show(inSet([0, 1, 2]));
  const animate = vi.spyOn(Element.prototype, 'animate');
  props.snapshot = inSet([2, 0, 1]);
  flushSync();
  const moved = animate.mock.contexts.filter((element) =>
    (element as Element).matches('ol.rows li'),
  );
  expect(moved.length).toBeGreaterThan(0);
  expect(animate.mock.calls[0]![1]).toMatchObject({ duration: 220 });
});

test('Export sets from the ⋮ shows how the export went, there among the sets', () => {
  const matchMedia = vi.spyOn(window, 'matchMedia').mockImplementation(
    (query: string) =>
      ({
        matches: false,
        media: query,
        addEventListener: () => {},
        removeEventListener: () => {},
      }) as unknown as MediaQueryList,
  );
  const sent: Action[] = [];
  // An export from before, in Settings: not shown here.
  const sets: Snapshot = {
    ...section('sets', 0),
    settings: { ...snapshot.settings, export: { type: 'Exported' } },
  };
  const { props } = show(sets);
  props.send = (action) => sent.push(action);
  flushSync();
  const status = () => document.querySelector('main [role="status"].export')?.textContent?.trim();
  expect(status()).toBeUndefined();

  document.querySelector<HTMLButtonElement>('button[aria-label="More options"]')!.click();
  flushSync();
  [...document.querySelectorAll<HTMLButtonElement>('[role="menuitem"]')]
    .find((item) => item.textContent?.trim() === 'Export sets')!
    .click();
  flushSync();
  expect(sent).toEqual([{ type: 'ExportSets' }]);
  // The core clears the last one as the export starts, and says how it went once the file is saved.
  props.snapshot = { ...sets, settings: { ...sets.settings, export: null } };
  flushSync();
  expect(status()).toBeUndefined();
  props.snapshot = { ...sets, settings: { ...sets.settings, export: { type: 'Exported' } } };
  flushSync();
  expect(status()).toBe('Favorites and sets exported');
  props.snapshot = {
    ...sets,
    settings: { ...sets.settings, export: { type: 'Failed', detail: 'disk full' } },
  };
  flushSync();
  expect(status()).toBe('Could not export sets: disk full');
  matchMedia.mockRestore();
});

test('the details pane slides back out to the right as it closes (#214)', async () => {
  // A landscape window: a portrait one shows the details in a sheet (#211).
  await page.viewport(1440, 900);
  await expect.poll(() => orientation.portrait).toBe(false);
  vi.spyOn(window, 'matchMedia').mockImplementation(
    (query: string) =>
      ({
        matches: query.includes('min-width'),
        media: query,
        addEventListener: () => {},
        removeEventListener: () => {},
      }) as unknown as MediaQueryList,
  );
  const shownSection = section('all', 3);
  const row = shownSection.rows[0]!;
  const { props } = show({
    ...shownSection,
    selection: { row, previous: null, next: null, position: null },
  });
  const pane = document.querySelector<HTMLElement>('aside.pane')!;
  for (const animation of pane.getAnimations()) animation.finish();
  const box = pane.getBoundingClientRect();
  props.snapshot = { ...shownSection, selection: null };
  flushSync();
  // Still there, where it stood, sliding back to the window's edge over Medium, emphasized, the reverse of its way in.
  expect(pane.isConnected).toBe(true);
  expect(pane.getBoundingClientRect().left).toBeCloseTo(box.left, 0);
  const slide = pane
    .getAnimations()
    .find((animation) =>
      (animation.effect as KeyframeEffect).getKeyframes().some((frame) => frame.transform),
    )!;
  const timing = slide.effect!.getComputedTiming();
  expect(timing.duration).toBe(220);
  expect(timing.direction).toBe('reverse');
  expect((slide.effect as KeyframeEffect).getKeyframes()[0]).toMatchObject({
    transform: 'translateX(100%)',
    easing: 'cubic-bezier(0.22, 0.25, 0, 1)',
  });
  for (const animation of pane.getAnimations()) animation.finish();
  await vi.waitFor(() => expect(pane.isConnected).toBe(false));
});
