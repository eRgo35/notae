import { flushSync, mount, unmount } from 'svelte';
import { afterEach, expect, test, vi } from 'vitest';
import golden from '../lib/core/golden-library.json';
import type { Action, SetCard, Snapshot } from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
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

const advent: SetCard = {
  id: 'set-1',
  name: 'Advent',
  date: null,
  count: 2,
  pieces: 2,
  notes: 0,
  edited: { type: 'Today' },
  previews: [],
  has_drawings: false,
  archived: false,
};

/** All scores with [count] of them, s0 a favourite, and the set Advent. */
const library = (count = 4): Snapshot => ({
  ...snapshot,
  section_key: 'all',
  library_layout: null,
  selection: null,
  set_cards: [advent],
  rows: Array.from({ length: count }, (_, i) => ({
    ...snapshot.rows[0]!,
    selection_id: `s${i}`,
    note_key: `k${i}`,
    number: String(i + 1),
    title: `Score ${i}`,
    favorite: i === 0,
  })),
});

function show(first: Snapshot = library()) {
  setLanguage('en');
  const sent: Action[] = [];
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(Library, {
    target,
    props: { snapshot: first, send: (action: Action) => sent.push(action), onLibrary: () => {} },
  });
  flushSync();
  const tile = (i: number) => target.querySelector<HTMLElement>(`[data-selection-id="s${i}"]`)!;
  const button = (name: string) =>
    [...target.querySelectorAll<HTMLButtonElement>('button')].find(
      (b) => b.textContent?.trim() === name || b.getAttribute('aria-label') === name,
    );
  const count = () => target.querySelector('.selection-count')?.textContent?.trim() ?? null;
  return { target, sent, tile, button, count };
}

const press = (
  element: HTMLElement,
  type: string,
  pointerType: string,
  init: PointerEventInit = {},
) =>
  element.dispatchEvent(
    new PointerEvent(type, { pointerId: 1, pointerType, isPrimary: true, bubbles: true, ...init }),
  );

const click = (element: HTMLElement, init: MouseEventInit = {}) => {
  element.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, ...init }));
  flushSync();
};

test('long_press_enters_selection: a pointer held 500 ms, mouse and touch', () => {
  for (const pointerType of ['mouse', 'touch']) {
    vi.useFakeTimers();
    const { tile, count, sent } = show();
    press(tile(1), 'pointerdown', pointerType);
    vi.advanceTimersByTime(499);
    flushSync();
    expect(count()).toBeNull();
    vi.advanceTimersByTime(1);
    flushSync();
    expect(count()).toBe('1 selected');
    // The click that ends the press neither opens the details nor puts the score back.
    press(tile(1), 'pointerup', pointerType);
    click(tile(1));
    expect(count()).toBe('1 selected');
    expect(tile(1).getAttribute('aria-pressed')).toBe('true');
    expect(tile(0).getAttribute('aria-pressed')).toBe('false');
    expect(sent.filter((a) => a.type === 'SelectScore')).toEqual([]);
    // While selecting, a tap picks another.
    click(tile(2));
    expect(count()).toBe('2 selected');
    void unmount(shown!);
    shown = null;
    document.body.replaceChildren();
    vi.useRealTimers();
  }
});

test('a press that moves away is not a long press', () => {
  vi.useFakeTimers();
  const { tile, count } = show();
  press(tile(1), 'pointerdown', 'touch', { clientX: 10, clientY: 10 });
  press(tile(1), 'pointermove', 'touch', { clientX: 10, clientY: 40 });
  vi.advanceTimersByTime(600);
  flushSync();
  expect(count()).toBeNull();
});

test('Ctrl-click and ⌘-click start and extend a selection, Shift-click picks a range', () => {
  const { tile, count, sent } = show(library(6));
  click(tile(1), { ctrlKey: true });
  expect(count()).toBe('1 selected');
  click(tile(2), { metaKey: true });
  expect(count()).toBe('2 selected');
  click(tile(5), { shiftKey: true });
  expect(count()).toBe('5 selected');
  click(tile(2), { ctrlKey: true });
  expect(count()).toBe('4 selected');
  expect(sent.filter((a) => a.type === 'SelectScore')).toEqual([]);
});

test("escape_leaves_selection: the app's Back ends the picking", () => {
  const { tile, count } = show();
  click(tile(0), { ctrlKey: true });
  expect(count()).toBe('1 selected');
  expect((shown as unknown as { back(): boolean }).back()).toBe(true);
  flushSync();
  expect(count()).toBeNull();
  expect(tile(0).hasAttribute('aria-pressed')).toBe(false);
  // Not picking: the core goes back.
  expect((shown as unknown as { back(): boolean }).back()).toBe(false);
});

test('All picks every score shown, and again none', () => {
  const { tile, count, button } = show();
  click(tile(0), { ctrlKey: true });
  click(button('All')!);
  expect(count()).toBe('4 selected');
  click(button('All')!);
  expect(count()).toBeNull();
});

test('add_to_set_sends_add_scores_to_set', () => {
  const { tile, count, button, sent } = show();
  click(tile(1), { ctrlKey: true });
  click(tile(3), { ctrlKey: true });
  click(button('Add to set')!);
  const dialog = document.querySelector<HTMLDialogElement>('dialog[open]')!;
  const set = [...dialog.querySelectorAll('button')].find((b) =>
    b.textContent?.includes('Advent'),
  )!;
  click(set);
  expect(sent).toContainEqual({ type: 'AddScoresToSet', set_id: 'set-1', note_keys: ['k1', 'k3'] });
  expect(count()).toBeNull();
});

test('share_sends_share_scores', () => {
  const { tile, button, sent, count } = show();
  click(tile(2), { ctrlKey: true });
  click(tile(0), { ctrlKey: true });
  click(button('Share')!);
  expect(sent).toContainEqual({ type: 'ShareScores', note_keys: ['k0', 'k2'] });
  expect(count()).toBeNull();
});

test('Favorite stars the picked scores; when all are, it takes them out', () => {
  const { tile, button, sent } = show();
  click(tile(0), { ctrlKey: true });
  click(tile(1), { ctrlKey: true });
  click(button('Favorite')!);
  expect(sent.filter((a) => a.type === 'ToggleFavorite')).toEqual([
    { type: 'ToggleFavorite', note_key: 'k1' },
  ]);
  click(tile(0), { ctrlKey: true });
  click(button('Unfavorite')!);
  expect(sent.filter((a) => a.type === 'ToggleFavorite')).toHaveLength(2);
});

test('details_only_with_one', () => {
  const { tile, button, sent, count } = show();
  click(tile(1), { ctrlKey: true });
  click(tile(2), { ctrlKey: true });
  expect(button('Details')!.disabled).toBe(true);
  click(tile(2), { ctrlKey: true });
  expect(button('Details')!.disabled).toBe(false);
  click(button('Details')!);
  expect(sent).toContainEqual({ type: 'SelectScore', selection_id: 's1' });
  expect(count()).toBeNull();
});

test('bar_slides_up_with_medium_motion', () => {
  const animate = vi.spyOn(Element.prototype, 'animate');
  const { tile, target } = show();
  click(tile(0), { ctrlKey: true });
  const bar = target.querySelector('[role="toolbar"]');
  expect(bar).not.toBeNull();
  const call = animate.mock.contexts.findIndex((element) => element === bar);
  expect(call).toBeGreaterThanOrEqual(0);
  const [frames, options] = animate.mock.calls[call]!;
  expect((frames as Keyframe[])[0]!.transform).toBe('translateY(100%)');
  expect(options).toMatchObject({ duration: 220, easing: 'cubic-bezier(0.22, 0.25, 0, 1)' });
});

test('Select in the details starts picking with that score and puts the keyboard in the bar', () => {
  const shownLibrary = library();
  const row = shownLibrary.rows[1]!;
  const { button, count, sent, target } = show({
    ...shownLibrary,
    selection: { row, previous: null, next: null, position: null },
  });
  const select = button('Select');
  expect(select).toBeDefined();
  click(select!);
  expect(count()).toBe('1 selected');
  expect(sent).toContainEqual({ type: 'ClearSelection' });
  const bar = target.querySelector('[role="toolbar"]')!;
  expect(bar.contains(document.activeElement)).toBe(true);
});

test('when picking ends, the keyboard goes back to the last picked score', () => {
  const { tile, button } = show();
  click(tile(1), { ctrlKey: true });
  click(tile(2), { ctrlKey: true });
  expect((shown as unknown as { back(): boolean }).back()).toBe(true);
  flushSync();
  expect(document.activeElement).toBe(tile(2));
  click(tile(3), { ctrlKey: true });
  button('Share')!.focus();
  click(button('Share')!);
  expect(document.activeElement).toBe(tile(3));
});

test('the cross ends the selection, nothing picked', () => {
  const { target, tile, count, sent } = show();
  vi.useFakeTimers();
  press(tile(1), 'pointerdown', 'mouse');
  vi.advanceTimersByTime(500);
  press(tile(1), 'pointerup', 'mouse');
  click(tile(1));
  flushSync();
  expect(count()).toBe('1 selected');
  click(target.querySelector<HTMLElement>('[aria-label="Cancel selection"]')!);
  flushSync();
  expect(count()).toBeNull();
  expect(sent).toEqual([]);
});
