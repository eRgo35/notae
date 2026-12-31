// Drawings and notes in the viewer: pdf.js documents are fakes.
import { flushSync, mount, tick, unmount } from 'svelte';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { page } from 'vitest/browser';
import golden from '../lib/core/golden-library.json';
import type {
  Action,
  LayoutPrefs,
  Overlay,
  Snapshot,
  Viewer as ViewerState,
} from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
import '../look.css';
import Viewer from './Viewer.svelte';

vi.mock('../lib/pdf', async (original) => ({
  ...(await original<typeof import('../lib/pdf')>()),
  openScore: async () => ({
    numPages: 2,
    getPage: async () => ({
      getViewport: ({ scale }: { scale: number }) => ({ width: 595 * scale, height: 842 * scale }),
      render: () => ({ promise: Promise.resolve(), cancel: () => {} }),
      cleanup: () => {},
    }),
    loadingTask: { destroy: async () => {} },
  }),
}));

const row = { ...(golden as Snapshot).rows[0]!, item_id: 'i1', score_note: 'slowly' };
const viewerOf = (more: Partial<ViewerState> = {}): ViewerState => ({
  uri: '',
  row,
  set_id: 's1',
  set_name: 'Advent',
  has_previous: false,
  has_next: true,
  set_position: { position: 1, total: 2 },
  set_has_lines: false,
  show_hint: false,
  overlay: null,
  overlay_set_only: false,
  content_changed: false,
  modern_from_page: null,
  versions: [],
  notes: null,
  bar_notes: [],
  ...more,
});
const layout: LayoutPrefs = {
  ...(golden as Snapshot).layout,
  viewer_layout: 'Pages',
  viewer_pages: 'One',
};

let shown: ReturnType<typeof mount> | null = null;
let actions: Action[] = [];

function show(viewer = viewerOf()) {
  const props = $state({
    viewer,
    layout,
    dir: 'g1',
    send: (action: Action) => void actions.push(action),
    onLibrary: () => {},
  });
  shown = mount(Viewer, {
    target: document.body.appendChild(document.createElement('div')),
    props,
  });
  return props;
}

const button = (name: string) =>
  document.querySelector<HTMLButtonElement>(`button[aria-label="${name}"]`) ??
  [...document.querySelectorAll('button')].find((b) => b.textContent?.trim() === name)!;
const layer = () => document.querySelector<SVGSVGElement>('svg.layer');

/** Drags a [type] pointer over the layer from (0.1, 0.1) to (0.5, 0.5) of the page. */
function drag(type: string): void {
  const svg = layer()!;
  const box = svg.getBoundingClientRect();
  const at = (x: number, y: number) => ({
    pointerId: 7,
    pointerType: type,
    buttons: 1,
    bubbles: true,
    cancelable: true,
    clientX: box.left + x * box.width,
    clientY: box.top + y * box.height,
  });
  svg.dispatchEvent(new PointerEvent('pointerdown', at(0.1, 0.1)));
  svg.dispatchEvent(new PointerEvent('pointermove', at(0.3, 0.3)));
  svg.dispatchEvent(new PointerEvent('pointermove', at(0.5, 0.5)));
  svg.dispatchEvent(new PointerEvent('pointerup', at(0.5, 0.5)));
  flushSync();
}

beforeEach(async () => {
  setLanguage('en');
  await page.viewport(1000, 800);
  actions = [];
});

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
});

test('a line drawn with a pen is saved, and the pen is reported once', async () => {
  show();
  await vi.waitFor(() => expect(document.querySelector('[role=img]')).not.toBeNull());
  expect(layer()).toBeNull();
  button('Draw').click();
  flushSync();
  await vi.waitFor(() => expect(layer()).not.toBeNull());
  drag('pen');
  drag('pen');
  expect(document.querySelectorAll('svg.layer polyline')).toHaveLength(2);
  button('Undo').click();
  flushSync();
  expect(document.querySelectorAll('svg.layer polyline')).toHaveLength(1);
  button('Done').click();
  flushSync();
  expect(actions.map((action) => action.type)).toEqual([
    'StylusSeen',
    'SaveScoreOverlay',
    'SaveScoreOverlay',
    'SaveScoreOverlay',
  ]);
  const saved = actions.at(-1) as Action & { type: 'SaveScoreOverlay' };
  expect(saved.note_key).toBe(row.note_key);
  expect(saved.overlay.content_key).toBe(row.note_key);
  expect(saved.overlay.pages).toHaveLength(1);
  expect(saved.overlay.pages[0]!.page).toBe(0);
  const points = saved.overlay.pages[0]!.strokes[0]!.points;
  expect(points).toHaveLength(6);
  expect(points[0]).toBeCloseTo(0.1, 2);
  expect(points[5]).toBeCloseTo(0.5, 2);
});

test('the next piece saves what was drawn on this one', async () => {
  const props = show();
  await vi.waitFor(() => expect(document.querySelector('[role=img]')).not.toBeNull());
  button('Draw').click();
  flushSync();
  await vi.waitFor(() => expect(layer()).not.toBeNull());
  drag('mouse');
  props.viewer = viewerOf({ row: { ...row, item_id: 'i2', note_key: 'other' } });
  await tick();
  flushSync();
  expect(actions).toHaveLength(1);
  expect(actions[0]).toMatchObject({ type: 'SaveScoreOverlay', note_key: row.note_key });
  expect(button('Draw').getAttribute('aria-pressed')).toBe('false');
});

test('each finished change is saved at once, so a page that goes away keeps it', async () => {
  show();
  await vi.waitFor(() => expect(document.querySelector('[role=img]')).not.toBeNull());
  button('Draw').click();
  flushSync();
  await vi.waitFor(() => expect(layer()).not.toBeNull());
  button('Highlighter').click();
  flushSync();
  expect(actions).toEqual([]);
  drag('mouse');
  expect(actions).toHaveLength(1);
  expect(actions[0]).toMatchObject({ type: 'SaveScoreOverlay', note_key: row.note_key });
  drag('mouse');
  button('Undo').click();
  flushSync();
  const saves = actions as (Action & { type: 'SaveScoreOverlay' })[];
  expect(saves.map((save) => save.overlay.pages[0]?.strokes.length)).toEqual([1, 2, 1]);
  button('Undo').click();
  flushSync();
  expect(saves.at(-1)!.overlay.pages).toEqual([]);
  // Done has nothing left to save.
  button('Done').click();
  flushSync();
  expect(actions).toHaveLength(4);
});

test('the chosen pen opens its colours on a phone, and draws in the one chosen (#247)', async () => {
  await page.viewport(390, 844);
  show();
  await vi.waitFor(() => expect(document.querySelector('[role=img]')).not.toBeNull());
  button('Draw').click();
  flushSync();
  await vi.waitFor(() => expect(layer()).not.toBeNull());
  const open = () => document.querySelector('.palette:popover-open');
  // One tap only changes the tool.
  button('Highlighter').click();
  flushSync();
  expect(open()).toBeNull();
  button('Pen').click();
  flushSync();
  button('Pen').click();
  flushSync();
  expect(open()).not.toBeNull();
  button('More colors').click();
  flushSync();
  button('Color 22').click();
  flushSync();
  expect(open()).toBeNull();
  expect(actions).toEqual([{ type: 'SetDrawColor', tool: 'pen', color: 0xff00897b }]);
  drag('mouse');
  const save = actions.at(-1) as Action & { type: 'SaveScoreOverlay' };
  expect(save.overlay.pages[0]!.strokes[0]).toMatchObject({ tool: 'pen', color: 0xff00897b });
});

test('a wide window has the colours in the bar', async () => {
  await page.viewport(1280, 800);
  show();
  await vi.waitFor(() => expect(document.querySelector('[role=img]')).not.toBeNull());
  button('Draw').click();
  flushSync();
  await vi.waitFor(() => expect(layer()).not.toBeNull());
  expect(button('Black').getAttribute('aria-pressed')).toBe('true');
  button('Highlighter').click();
  flushSync();
  button('Pink').click();
  flushSync();
  expect(button('Pink').getAttribute('aria-pressed')).toBe('true');
  expect(actions).toEqual([{ type: 'SetDrawColor', tool: 'highlighter', color: 0x66ff9ec7 }]);
  button('Eraser').click();
  flushSync();
  expect(document.querySelector('.tools > .colors')).toBeNull();
});

test('drawing again before the core answers starts from what was saved', async () => {
  const props = show();
  await vi.waitFor(() => expect(document.querySelector('[role=img]')).not.toBeNull());
  button('Draw').click();
  flushSync();
  await vi.waitFor(() => expect(layer()).not.toBeNull());
  drag('mouse');
  button('Done').click();
  flushSync();
  // No snapshot yet: the line stays on the page, and the next session has it.
  expect(document.querySelectorAll('svg.layer polyline')).toHaveLength(1);
  button('Draw').click();
  flushSync();
  expect(document.querySelectorAll('svg.layer polyline')).toHaveLength(1);
  drag('mouse');
  button('Done').click();
  flushSync();
  const last = actions.at(-1) as Action & { type: 'SaveScoreOverlay' };
  expect(last.overlay.pages[0]!.strokes).toHaveLength(2);
  // The core's snapshot with the first save, then the second: what is shown stays the newest.
  props.viewer = viewerOf({
    overlay: (actions[0] as Action & { type: 'SaveScoreOverlay' }).overlay,
  });
  await tick();
  expect(document.querySelectorAll('svg.layer polyline')).toHaveLength(2);
  expect(document.querySelector('main[data-saving]')).not.toBeNull();
  // The core keeps f32 numbers.
  const f32: Overlay = JSON.parse(JSON.stringify(last.overlay), (_, value: unknown) =>
    typeof value === 'number' ? Math.fround(value) : value,
  );
  props.viewer = viewerOf({ overlay: f32 });
  await tick();
  expect(document.querySelectorAll('svg.layer polyline')).toHaveLength(2);
  expect(document.querySelector('main[data-saving]')).toBeNull();
});

test('drawings show over the page and can be hidden', async () => {
  const overlay: Overlay = {
    content_key: row.note_key,
    pages: [
      {
        page: 0,
        strokes: [{ tool: 'pen', color: 0xff000000, width: 0.003, points: [0, 0, 1, 1] }],
        texts: [{ x: 0.5, y: 0.5, text: 'breathe', size: 0.025 }],
      },
    ],
  };
  show(viewerOf({ overlay }));
  await vi.waitFor(() => expect(document.querySelector('svg.layer polyline')).not.toBeNull());
  expect(document.querySelector('svg.layer text')?.textContent).toBe('breathe');
  // Not Draw's pencil beside it: an eye, struck through.
  const glyph = (name: string) => button(name).querySelector('svg')!.innerHTML;
  expect(glyph('Hide drawings')).not.toBe(glyph('Draw'));
  expect(button('Hide drawings').querySelector('svg circle')).not.toBeNull();
  button('Hide drawings').click();
  flushSync();
  expect(layer()).toBeNull();
  button('Show drawings').click();
  flushSync();
  expect(layer()).not.toBeNull();
});

test('a text is sized by the page height, as on Android', async () => {
  const overlay: Overlay = {
    content_key: row.note_key,
    pages: [{ page: 0, strokes: [], texts: [{ x: 0.1, y: 0.1, text: 'rit.', size: 0.025 }] }],
  };
  show(viewerOf({ overlay }));
  await vi.waitFor(() => expect(document.querySelector('svg.layer text')).not.toBeNull());
  const height = layer()!.getBoundingClientRect().height;
  const size = Number(document.querySelector('svg.layer text')!.getAttribute('font-size'));
  expect(size).toBeCloseTo(0.025 * height, 3);
});

test('Notes shows the score note and the set note', async () => {
  show(viewerOf({ row: { ...row, set_note: 'cantor only' } }));
  button('Notes').click();
  flushSync();
  const dialog = document.querySelector('dialog[open]')!;
  expect(dialog.querySelector('h2')?.textContent).toBe('Notes');
  expect(dialog.textContent).toContain('slowly');
  expect(dialog.textContent).toContain('Note for Advent');
  expect(dialog.textContent).toContain('cantor only');
});

/** The library's viewer: the score opened by itself, not from a set. */
const libraryViewer = (more: Partial<ViewerState> = {}) =>
  viewerOf({
    set_id: null,
    set_name: null,
    has_next: false,
    set_position: null,
    set_has_lines: false,
    row: { ...row, item_id: null },
    ...more,
  });
const setOnly = () => document.querySelector<HTMLInputElement>('[role=toolbar] input[role=switch]');
/** Draws from the toolbar's Draw and waits for the layer. */
async function startDrawing(): Promise<void> {
  await vi.waitFor(() => expect(document.querySelector('[role=img]')).not.toBeNull());
  button('Draw').click();
  flushSync();
  await vi.waitFor(() => expect(layer()).not.toBeNull());
}
const lineOn: Overlay = {
  content_key: row.note_key,
  pages: [
    {
      page: 0,
      strokes: [{ tool: 'pen', color: 0xff000000, width: 0.003, points: [0, 0, 1, 1] }],
      texts: [],
    },
  ],
};

test('draw_available_outside_sets', async () => {
  show(libraryViewer());
  await startDrawing();
  expect(button('Draw').getAttribute('aria-pressed')).toBe('true');
  drag('mouse');
  expect(document.querySelectorAll('svg.layer polyline')).toHaveLength(1);
});

test('save_outside_set_sends_save_score_overlay', async () => {
  show(libraryViewer());
  await startDrawing();
  drag('mouse');
  button('Done').click();
  flushSync();
  expect(actions).toHaveLength(1);
  const saved = actions[0] as Action & { type: 'SaveScoreOverlay' };
  expect(saved.type).toBe('SaveScoreOverlay');
  expect(saved.note_key).toBe(row.note_key);
  expect(saved.overlay.content_key).toBe(row.note_key);
  expect(saved.overlay.pages[0]!.strokes).toHaveLength(1);
});

test("a score's marks show in the library's viewer and can be hidden", async () => {
  show(libraryViewer({ overlay: lineOn }));
  await vi.waitFor(() => expect(document.querySelector('svg.layer polyline')).not.toBeNull());
  button('Hide drawings').click();
  flushSync();
  expect(layer()).toBeNull();
});

test('in_set_saves_to_score_by_default', async () => {
  show();
  await startDrawing();
  expect(setOnly()?.checked).toBe(false);
  drag('mouse');
  expect(actions).toHaveLength(1);
  expect(actions[0]).toMatchObject({ type: 'SaveScoreOverlay', note_key: row.note_key });
});

test('switch_hidden_outside_sets', async () => {
  show(libraryViewer());
  await startDrawing();
  expect(document.querySelector('[role=toolbar]')).not.toBeNull();
  expect(setOnly()).toBeNull();
  expect(document.body.textContent).not.toContain('In this set only');
});

test('set_only_on_copies_marks', async () => {
  show();
  await startDrawing();
  drag('mouse');
  setOnly()!.click();
  flushSync();
  expect(actions.at(-1)).toEqual({
    type: 'SetOverlaySetOnly',
    set_id: 's1',
    item_id: 'i1',
    set_only: true,
  });
  expect(setOnly()!.checked).toBe(true);
  // The core copied the score's marks to the item; later strokes go to the item, on top of them.
  expect(document.querySelectorAll('svg.layer polyline')).toHaveLength(1);
  drag('mouse');
  const saved = actions.at(-1) as Action & { type: 'SaveOverlay' };
  expect(saved).toMatchObject({ type: 'SaveOverlay', set_id: 's1', item_id: 'i1' });
  expect(saved.overlay.pages[0]!.strokes).toHaveLength(2);
  expect(actions.filter((action) => action.type === 'SaveScoreOverlay')).toHaveLength(1);
});

test('set_only_off_confirms_then_clears', async () => {
  const props = show(viewerOf({ overlay: lineOn, overlay_set_only: true }));
  await startDrawing();
  expect(setOnly()!.checked).toBe(true);
  expect(document.querySelectorAll('svg.layer polyline')).toHaveLength(1);
  // Cancel keeps the set's own marks.
  setOnly()!.click();
  flushSync();
  const dialog = () => document.querySelector('dialog[open]');
  expect(dialog()?.querySelector('h2')?.textContent).toBe('Use the score’s marks here?');
  expect(dialog()?.textContent).toContain('This set’s own marks are removed.');
  button('Cancel').click();
  flushSync();
  expect(dialog()).toBeNull();
  expect(actions).toEqual([]);
  expect(setOnly()!.checked).toBe(true);
  // Confirm removes them.
  setOnly()!.click();
  flushSync();
  button('Use the score’s marks').click();
  flushSync();
  expect(actions).toEqual([
    { type: 'SetOverlaySetOnly', set_id: 's1', item_id: 'i1', set_only: false },
  ]);
  // The core's snapshot brings the score's marks (none here), and drawing goes on on the score.
  props.viewer = viewerOf({ overlay: null, overlay_set_only: false });
  await tick();
  flushSync();
  await vi.waitFor(() => expect(layer()).not.toBeNull());
  expect(setOnly()!.checked).toBe(false);
  expect(document.querySelectorAll('svg.layer polyline')).toHaveLength(0);
  drag('mouse');
  expect(actions.at(-1)).toMatchObject({ type: 'SaveScoreOverlay', note_key: row.note_key });
});
