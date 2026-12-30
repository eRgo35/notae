import { flushSync, mount, unmount } from 'svelte';
import golden from '../lib/core/golden-library.json';
import { afterEach, expect, test, vi } from 'vitest';
import type { Action, SetEntry, Snapshot } from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
import SetView from './SetView.svelte';

let shown: ReturnType<typeof mount> | null = null;

const entries: SetEntry[] = ['A', 'B', 'C'].map((text, position) => ({
  type: 'Note',
  position,
  item_id: `id-${text}`,
  text,
}));

function render(sent: Action[], shownEntries = entries): HTMLElement {
  setLanguage('en');
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(SetView, {
    target,
    props: {
      entries: shownEntries,
      selectedId: null,
      view: 'List',
      onOpen: () => {},
      onMore: () => {},
      send: (action: Action) => sent.push(action),
    },
  });
  flushSync();
  return target;
}

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
});

function pointer(type: string, x: number, y: number, pointerType = 'mouse'): PointerEvent {
  return new PointerEvent(type, {
    pointerId: 1,
    pointerType,
    isPrimary: true,
    clientX: x,
    clientY: y,
    bubbles: true,
    cancelable: true,
  });
}

const tiles = (target: HTMLElement) => [...target.querySelectorAll<HTMLElement>('ol.grid > li')];

/** The middle of a tile where the grid laid it out. */
function middle(tile: HTMLElement): [number, number] {
  const grid = tile.parentElement!.getBoundingClientRect();
  return [
    grid.left + tile.offsetLeft + tile.offsetWidth / 2,
    grid.top + tile.offsetTop + tile.offsetHeight / 2,
  ];
}

/** The transform that puts one tile on another's place, measured before any of them moves. */
function steps(all: HTMLElement[]): (from: HTMLElement, to: HTMLElement) => string {
  const at = new Map(all.map((tile) => [tile, tile.getBoundingClientRect()]));
  return (from, to) => {
    const [was, now] = [at.get(from)!, at.get(to)!];
    return `translate(${now.left - was.left}px, ${now.top - was.top}px)`;
  };
}

test('a tile dragged with the mouse over the third sends one MoveSetItemTo and opens nothing', () => {
  const sent: Action[] = [];
  const target = render(sent);
  const [a, b, c] = tiles(target);
  const step = steps(tiles(target));
  const note = a!.querySelector<HTMLElement>('.note')!;
  note.dispatchEvent(pointer('pointerdown', ...middle(a!)));
  note.dispatchEvent(pointer('pointermove', ...middle(b!)));
  flushSync();
  // Over B: B moves into A's place, C stays.
  expect(b!.style.transform).toBe(step(b!, a!));
  expect(c!.style.transform).toBe('');
  note.dispatchEvent(pointer('pointermove', ...middle(c!)));
  flushSync();
  expect(b!.style.transform).toBe(step(b!, a!));
  expect(c!.style.transform).toBe(step(c!, b!));
  note.dispatchEvent(pointer('pointerup', ...middle(c!)));
  note.click();
  flushSync();
  expect(sent).toEqual([{ type: 'MoveSetItemTo', item_id: 'id-A', index: 2 }]);
  expect(document.querySelector('dialog[open]')).toBeNull();
  // Dropped, the core not yet answered: everything stays where it shows, A settling on its slot.
  expect(a!.style.transform).toBe(step(a!, c!));
  expect(b!.style.transform).toBe(step(b!, a!));
  expect(c!.style.transform).toBe(step(c!, b!));
});

test('a finger lifts a tile only after holding it, and one that moves first scrolls', () => {
  vi.useFakeTimers();
  try {
    const sent: Action[] = [];
    const [a, b] = tiles(render(sent));
    const note = a!.querySelector<HTMLElement>('.note')!;
    const touch = (type: string, tile: HTMLElement) =>
      note.dispatchEvent(pointer(type, ...middle(tile), 'touch'));
    touch('pointerdown', a!);
    touch('pointermove', b!);
    vi.advanceTimersByTime(600);
    touch('pointerup', b!);
    flushSync();
    expect(sent).toEqual([]);

    touch('pointerdown', a!);
    vi.advanceTimersByTime(500);
    flushSync();
    expect(a!.classList).toContain('dragged');
    touch('pointermove', b!);
    touch('pointerup', b!);
    expect(sent).toEqual([{ type: 'MoveSetItemTo', item_id: 'id-A', index: 1 }]);
  } finally {
    vi.useRealTimers();
  }
});

test('a tile held and let go where it was sends and opens nothing; the next press opens it', () => {
  vi.useFakeTimers();
  try {
    const sent: Action[] = [];
    const [a] = tiles(render(sent));
    const note = a!.querySelector<HTMLElement>('.note')!;
    note.dispatchEvent(pointer('pointerdown', ...middle(a!), 'touch'));
    vi.advanceTimersByTime(500);
    note.dispatchEvent(pointer('pointerup', ...middle(a!), 'touch'));
    note.click();
    flushSync();
    expect(sent).toEqual([]);
    expect(document.querySelector('dialog[open]')).toBeNull();
    note.click();
    flushSync();
    expect(document.querySelector('dialog[open]')).not.toBeNull();
  } finally {
    vi.useRealTimers();
  }
});

test("the app's Back (Escape) and a cancelled pointer put the tile back and send nothing", () => {
  const sent: Action[] = [];
  const [a, , c] = tiles(render(sent));
  const view = shown as unknown as { back(): boolean };
  const note = a!.querySelector<HTMLElement>('.note')!;
  const drag = () => {
    note.dispatchEvent(pointer('pointerdown', ...middle(a!)));
    note.dispatchEvent(pointer('pointermove', ...middle(c!)));
    flushSync();
    expect(a!.style.transform).not.toBe('');
  };
  drag();
  expect(view.back()).toBe(true);
  flushSync();
  expect(a!.style.transform).toBe('');
  note.dispatchEvent(pointer('pointerup', ...middle(c!)));
  expect(view.back()).toBe(false);

  drag();
  note.dispatchEvent(pointer('pointercancel', ...middle(c!)));
  flushSync();
  expect(a!.style.transform).toBe('');
  expect(sent).toEqual([]);
});

test('Ctrl + ← and → and the hidden buttons move an entry one place, not past the ends', () => {
  const sent: Action[] = [];
  const target = render(sent);
  const notes = [...target.querySelectorAll<HTMLElement>('.note')];
  const press = (note: HTMLElement, key: string, ctrlKey = true) =>
    note.dispatchEvent(new KeyboardEvent('keydown', { key, ctrlKey, bubbles: true }));
  press(notes[0]!, 'ArrowLeft');
  press(notes[0]!, 'ArrowRight', false);
  expect(sent).toEqual([]);
  press(notes[0]!, 'ArrowRight');
  press(notes[2]!, 'ArrowLeft');
  byText(target, 'Move B up').click();
  byText(target, 'Move B down').click();
  expect(sent).toEqual([
    { type: 'MoveSetItem', item_id: 'id-A', delta: 1 },
    { type: 'MoveSetItem', item_id: 'id-C', delta: -1 },
    { type: 'MoveSetItem', item_id: 'id-B', delta: -1 },
    { type: 'MoveSetItem', item_id: 'id-B', delta: 1 },
  ]);
  expect(byText(target, 'Move A up')).toBeUndefined();
  expect(byText(target, 'Move C down')).toBeUndefined();
});

const pieces: SetEntry[] = [
  entries[0]!,
  ...(['Kyrie', 'Gloria'] as const).map((title, i): SetEntry => ({
    type: 'Piece',
    row: {
      ...(golden as Snapshot).rows[0]!,
      selection_id: `p${i}`,
      note_key: `k${i}`,
      item_id: `item-${title}`,
      relative_path: `${title}.pdf`,
      title,
    },
  })),
];

const byText = (target: HTMLElement, text: string) =>
  [...target.querySelectorAll<HTMLButtonElement>('button')].find(
    (b) => b.textContent?.trim() === text || b.getAttribute('aria-label') === text,
  )!;

test('an open set is the grid of its pages, in the Compact layout too', () => {
  const target = render([], pieces);
  expect(target.querySelectorAll('ol.grid .card, ol.grid .note').length).toBe(pieces.length);
});

test('a dialog fades out with what it showed (#214)', () => {
  const target = render([], entries);
  [...target.querySelectorAll<HTMLButtonElement>('button.note')][0]!.click();
  flushSync();
  const dialog = document.querySelector<HTMLDialogElement>('dialog[open]')!;
  expect(dialog.querySelector('.quote')?.textContent).toBe('A');
  dialog.dispatchEvent(new Event('cancel', { cancelable: true }));
  flushSync();
  expect(dialog.open).toBe(false);
  // Its copy leaves with the note and its actions on it, not an empty box.
  const copy = document.querySelector<HTMLDialogElement>('dialog.leaving')!;
  expect(copy.querySelector('h2')?.textContent).toBe('Edit note');
  expect(copy.querySelector('.quote')?.textContent).toBe('A');
});

test('start_opens_first_piece', () => {
  const sent: Action[] = [];
  const target = render(sent, pieces);
  byText(target, 'Start').click();
  expect(sent).toEqual([
    { type: 'OpenPdf', relative_path: 'Kyrie.pdf', note_key: 'k0', item_id: 'item-Kyrie' },
  ]);
});

test('a set of notes only has no Start', () => {
  const target = render([], entries);
  expect(byText(target, 'Start')).toBeUndefined();
});

test("a note's Remove from set sends its id", () => {
  const sent: Action[] = [];
  const target = render(sent, entries);
  [...target.querySelectorAll<HTMLButtonElement>('button.note')][1]!.click();
  flushSync();
  const dialog = document.querySelector<HTMLDialogElement>('dialog[open]')!;
  [...dialog.querySelectorAll('button')]
    .find((b) => b.textContent?.trim() === 'Remove from set')!
    .click();
  flushSync();
  expect(sent).toContainEqual({ type: 'RemoveSetItem', item_id: 'id-B' });
});

test("a note's Edit note opens the editor with its text", () => {
  const target = render([], entries);
  [...target.querySelectorAll<HTMLButtonElement>('button.note')][1]!.click();
  flushSync();
  const dialog = document.querySelector<HTMLDialogElement>('dialog[open]')!;
  [...dialog.querySelectorAll('button')]
    .find((b) => b.textContent?.trim() === 'Edit note')!
    .click();
  flushSync();
  expect(document.querySelector<HTMLTextAreaElement>('dialog[open] textarea')?.value).toBe('B');
});
