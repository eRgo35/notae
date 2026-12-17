import { flushSync, mount, unmount } from 'svelte';
import golden from '../lib/core/golden-library.json';
import { afterEach, expect, test } from 'vitest';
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

function render(sent: Action[], shownEntries = entries, reordering = true): HTMLElement {
  setLanguage('en');
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(SetView, {
    target,
    props: {
      setId: 'set-1',
      entries: shownEntries,
      reordering,
      selectedId: null,
      send: (action: Action) => sent.push(action),
    },
  });
  return target;
}

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
});

function pointer(type: string, y: number): PointerEvent {
  return new PointerEvent(type, { pointerId: 1, clientY: y, bubbles: true, cancelable: true });
}

const handle = (target: HTMLElement, name: string) =>
  target.querySelector<HTMLElement>(`button[aria-label="Drag to reorder ${name}"]`)!;

test('dragging a handle down two rows sends one MoveSetItemTo', () => {
  const sent: Action[] = [];
  const target = render(sent);
  const grip = handle(target, 'A');
  const height = grip.closest('li')!.getBoundingClientRect().height;
  grip.dispatchEvent(pointer('pointerdown', 100));
  grip.dispatchEvent(pointer('pointermove', 100 + height * 2));
  grip.dispatchEvent(pointer('pointerup', 100 + height * 2));
  expect(sent).toEqual([{ type: 'MoveSetItemTo', item_id: 'id-A', index: 2 }]);
});

test('the rows a dragged row passes make room, one row the other way, and keep it until the order arrives', () => {
  const sent: Action[] = [];
  const target = render(sent);
  const grip = handle(target, 'A');
  const [a, b, c] = [...target.querySelectorAll('li')];
  const pitch = b!.getBoundingClientRect().top - a!.getBoundingClientRect().top;
  grip.dispatchEvent(pointer('pointerdown', 100));
  grip.dispatchEvent(pointer('pointermove', 100 + pitch * 1.4));
  flushSync();
  // A is over B: B moves up into A's place, C stays.
  expect(b!.style.transform).toBe(`translateY(${-pitch}px)`);
  expect(c!.style.transform).toBe('');
  grip.dispatchEvent(pointer('pointermove', 100 + pitch * 2));
  flushSync();
  expect(c!.style.transform).toBe(`translateY(${-pitch}px)`);
  // Back over B's place only: C goes back down.
  grip.dispatchEvent(pointer('pointermove', 100 + pitch * 0.8));
  flushSync();
  expect(c!.style.transform).toBe('');

  grip.dispatchEvent(pointer('pointermove', 100 + pitch * 2.2));
  grip.dispatchEvent(pointer('pointerup', 100 + pitch * 2.2));
  flushSync();
  expect(sent).toEqual([{ type: 'MoveSetItemTo', item_id: 'id-A', index: 2 }]);
  // Dropped, the core not yet answered: everything stays where it shows, A settling on its slot.
  expect(b!.style.transform).toBe(`translateY(${-pitch}px)`);
  expect(c!.style.transform).toBe(`translateY(${-pitch}px)`);
  expect(a!.style.transform).toBe(`translateY(${pitch * 2}px)`);
});

test('the drag handle is out of the tab order', () => {
  const grip = handle(render([]), 'A');
  expect(grip.getAttribute('tabindex')).toBe('-1');
});

test('a drag dropped at its start sends nothing', () => {
  const sent: Action[] = [];
  const grip = handle(render(sent), 'B');
  grip.dispatchEvent(pointer('pointerdown', 100));
  grip.dispatchEvent(pointer('pointermove', 110));
  grip.dispatchEvent(pointer('pointerup', 100));
  expect(sent).toEqual([]);
});

test("the app's Back (Escape) puts the row back and sends nothing", () => {
  const sent: Action[] = [];
  const target = render(sent);
  const grip = handle(target, 'A');
  const row = grip.closest('li')!;
  grip.dispatchEvent(pointer('pointerdown', 100));
  grip.dispatchEvent(pointer('pointermove', 300));
  flushSync();
  expect(row.style.transform).not.toBe('');
  expect((shown as unknown as { back(): boolean }).back()).toBe(true);
  flushSync();
  expect(row.style.transform).toBe('');
  grip.dispatchEvent(pointer('pointerup', 300));
  expect(sent).toEqual([]);
  // No drag: the core goes back.
  expect((shown as unknown as { back(): boolean }).back()).toBe(false);
});

test('a cancelled pointer puts the row back and sends nothing', () => {
  const sent: Action[] = [];
  const target = render(sent);
  const grip = handle(target, 'A');
  const row = grip.closest('li')!;
  grip.dispatchEvent(pointer('pointerdown', 100));
  grip.dispatchEvent(pointer('pointermove', 300));
  grip.dispatchEvent(pointer('pointercancel', 300));
  flushSync();
  expect(row.style.transform).toBe('');
  expect(sent).toEqual([]);
});

/** A set with the note A and the pieces Kyrie (No. 2) and Gloria (No. 1). */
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

test('set_rows_reorder_by_drag: a row is dragged in place, without reorder mode', () => {
  const sent: Action[] = [];
  const target = render(sent, pieces, false);
  expect(target.querySelector('ol.rows')).not.toBeNull();
  const grip = handle(target, 'Gloria');
  const height = grip.closest('li')!.getBoundingClientRect().height;
  grip.dispatchEvent(pointer('pointerdown', 300));
  grip.dispatchEvent(pointer('pointermove', 300 - height * 2));
  flushSync();
  // The dragged row lifts: its scale and shadow move over Medium, its place follows the pointer at once.
  const lifted = grip.closest('li')!;
  expect(lifted.classList.contains('dragged')).toBe(true);
  expect(lifted.style.transform).toMatch(/^translateY\([-\d.]+px\)$/);
  expect(getComputedStyle(lifted).transitionProperty).toBe('scale, box-shadow');
  grip.dispatchEvent(pointer('pointerup', 300 - height * 2));
  expect(sent).toEqual([{ type: 'MoveSetItemTo', item_id: 'item-Gloria', index: 0 }]);
});

test('set_menu_sort_by_number_sends_sort_set', () => {
  const sent: Action[] = [];
  const target = render(sent, pieces, false);
  byText(target, 'Set options').click();
  flushSync();
  byText(document.body, 'Sort by number').click();
  expect(sent).toEqual([{ type: 'SortSet', set_id: 'set-1', by: 'Number' }]);
  byText(target, 'Set options').click();
  flushSync();
  byText(document.body, 'Sort by title').click();
  expect(sent.at(-1)).toEqual({ type: 'SortSet', set_id: 'set-1', by: 'Title' });
});

test('set_menu_drops_down_from_its_button (#214)', () => {
  const sent: Action[] = [];
  const target = render(sent, pieces, false);
  const more = byText(target, 'Set options');
  expect(more.getAttribute('aria-haspopup')).toBe('menu');
  more.click();
  flushSync();
  expect(target.querySelector('dialog[open]')).toBeNull();
  const menu = target.querySelector<HTMLElement>('[role="menu"]')!;
  expect(menu.matches(':popover-open')).toBe(true);
  expect(menu.getAttribute('aria-label')).toBe('Set options');
  const items = [...menu.querySelectorAll<HTMLButtonElement>('[role="menuitem"]')];
  expect(items.map((item) => item.textContent?.trim())).toEqual([
    'Sort by number',
    'Sort by title',
  ]);
  expect(document.activeElement).toBe(items[0]);
  // Its end under the button's end, as the ⋮ is at the end of its bar.
  const [box, at] = [more.getBoundingClientRect(), menu.getBoundingClientRect()];
  expect(at.top).toBeGreaterThanOrEqual(box.bottom);
  expect(Math.round(at.right)).toBe(Math.min(Math.round(box.right), window.innerWidth - 10));
  document.activeElement!.dispatchEvent(
    new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }),
  );
  flushSync();
  expect(target.querySelector('[role="menu"]')).toBeNull();
  expect(document.activeElement).toBe(more);
  expect(sent).toEqual([]);
});

test('set_menu: with fewer than two entries both sorts are off', () => {
  const target = render([], [entries[0]!], false);
  byText(target, 'Set options').click();
  flushSync();
  const items = [...target.querySelectorAll<HTMLButtonElement>('[role="menu"] [role="menuitem"]')];
  expect(items.map((item) => item.disabled)).toEqual([true, true]);
});

test('a dialog fades out with what it showed (#214)', () => {
  const target = render([], entries, false);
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
  const target = render(sent, pieces, false);
  byText(target, 'Start').click();
  expect(sent).toEqual([
    { type: 'OpenPdf', relative_path: 'Kyrie.pdf', note_key: 'k0', item_id: 'item-Kyrie' },
  ]);
});

test('a set of notes only has no Start', () => {
  const target = render([], entries, false);
  expect(byText(target, 'Start')).toBeUndefined();
});

test("a note's Remove from set sends its id", () => {
  const sent: Action[] = [];
  const target = render(sent, entries, false);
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
  const target = render([], entries, false);
  [...target.querySelectorAll<HTMLButtonElement>('button.note')][1]!.click();
  flushSync();
  const dialog = document.querySelector<HTMLDialogElement>('dialog[open]')!;
  [...dialog.querySelectorAll('button')]
    .find((b) => b.textContent?.trim() === 'Edit note')!
    .click();
  flushSync();
  expect(document.querySelector<HTMLTextAreaElement>('dialog[open] textarea')?.value).toBe('B');
});
