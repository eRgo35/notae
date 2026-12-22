import { flushSync, mount, unmount } from 'svelte';
import type { PDFDocumentProxy } from 'pdfjs-dist';
import { afterEach, expect, test, vi } from 'vitest';
import golden from '../lib/core/golden-library.json';
import type { Action, Row, Snapshot } from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
import { openScore } from '../lib/pdf';
import Details from './Details.svelte';

vi.mock('../lib/pdf', { spy: true });

const snapshot = golden as Snapshot;
let shown: ReturnType<typeof mount> | null = null;

function render(
  sent: Action[],
  row: Row,
  setName: string | null = null,
  dir: string | null = null,
): HTMLElement {
  setLanguage('en');
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(Details, {
    target,
    props: {
      selection: { row, previous: null, next: null, position: null },
      send: (action: Action) => sent.push(action),
      setName,
      dir,
    },
  });
  return target;
}

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
});

const button = (name: string) =>
  [...document.querySelectorAll('button')].find(
    (b) => b.textContent?.trim() === name || b.getAttribute('aria-label') === name,
  )!;

test('the star, Add to set and Edit details send their actions', () => {
  const sent: Action[] = [];
  const row = snapshot.rows[0]!;
  render(sent, row);
  button('Add to favorites').click();
  button('Add to set…').click();
  button('Edit details').click();
  expect(sent).toEqual([
    { type: 'ToggleFavorite', note_key: row.note_key },
    { type: 'AddToSet', note_key: row.note_key },
    { type: 'EditMetadata', note_key: row.note_key },
  ]);
  expect(document.body.textContent).not.toContain('Remove from set');
});

test('a score note is edited and saved', () => {
  const sent: Action[] = [];
  const row = { ...snapshot.rows[0]!, score_note: 'slowly' };
  render(sent, row);
  expect(document.body.textContent).toContain('slowly');
  button('Edit note').click();
  flushSync();
  const field = document.querySelector('dialog textarea') as HTMLTextAreaElement;
  expect(field.value).toBe('slowly');
  field.value = 'very slowly';
  field.dispatchEvent(new Event('input'));
  button('Save note').click();
  expect(sent).toEqual([{ type: 'SaveScoreNote', note_key: row.note_key, text: 'very slowly' }]);
});

test('in a set, the piece has its set note and Remove from set', () => {
  const sent: Action[] = [];
  const row = { ...snapshot.rows[0]!, item_id: 'i1', set_note: 'cantor only' };
  render(sent, row, 'Advent');
  expect(document.body.textContent).toContain('cantor only');
  expect(document.body.textContent).toContain('Note for Advent');
  button('Remove from set').click();
  expect(sent).toEqual([{ type: 'RemoveSetItem', item_id: 'i1' }]);
});

test('Open score stays under a press while the page count comes in (#245)', async () => {
  let counted: (pdf: PDFDocumentProxy) => void = () => {};
  vi.mocked(openScore).mockReturnValueOnce(new Promise((resolve) => (counted = resolve)));
  render([], snapshot.rows[0]!, null, 'pressed');
  flushSync();
  const open = button('Open score');
  open.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true }));
  counted({
    numPages: 10,
    loadingTask: { destroy: async () => {} },
  } as unknown as PDFDocumentProxy);
  await new Promise((resolve) => setTimeout(resolve, 50));
  expect(document.body.textContent).not.toContain('Page 1 of 10');
  open.dispatchEvent(new PointerEvent('pointerup', { bubbles: true }));
  await vi.waitFor(() => expect(document.body.textContent).toContain('Page 1 of 10'));
});
