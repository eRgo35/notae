import { flushSync, mount, unmount } from 'svelte';
import { afterEach, expect, test } from 'vitest';
import type { Action, SetEntry } from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
import SetView from './SetView.svelte';

let shown: ReturnType<typeof mount> | null = null;

const entries: SetEntry[] = ['A', 'B', 'C'].map((text, position) => ({
  type: 'Note',
  position,
  item_id: `id-${text}`,
  text,
}));

function render(sent: Action[]): HTMLElement {
  setLanguage('en');
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(SetView, {
    target,
    props: {
      entries,
      view: 'List',
      reordering: true,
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

test('Escape puts the row back and sends nothing', () => {
  const sent: Action[] = [];
  const target = render(sent);
  const grip = handle(target, 'A');
  const row = grip.closest('li')!;
  grip.dispatchEvent(pointer('pointerdown', 100));
  grip.dispatchEvent(pointer('pointermove', 300));
  flushSync();
  expect(row.style.transform).not.toBe('');
  window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
  flushSync();
  expect(row.style.transform).toBe('');
  grip.dispatchEvent(pointer('pointerup', 300));
  expect(sent).toEqual([]);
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
