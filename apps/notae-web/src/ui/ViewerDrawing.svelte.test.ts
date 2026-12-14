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
  show_hint: false,
  overlay: null,
  content_changed: false,
  modern_from_page: null,
  chant_pages: null,
  modern_pages: null,
  notes: null,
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
    'SaveOverlay',
    'SaveOverlay',
    'SaveOverlay',
  ]);
  const saved = actions.at(-1) as Action & { type: 'SaveOverlay' };
  expect(saved.set_id).toBe('s1');
  expect(saved.item_id).toBe('i1');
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
  expect(actions[0]).toMatchObject({ type: 'SaveOverlay', item_id: 'i1' });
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
  expect(actions[0]).toMatchObject({ type: 'SaveOverlay', item_id: 'i1' });
  drag('mouse');
  button('Undo').click();
  flushSync();
  const saves = actions as (Action & { type: 'SaveOverlay' })[];
  expect(saves.map((save) => save.overlay.pages[0]?.strokes.length)).toEqual([1, 2, 1]);
  button('Undo').click();
  flushSync();
  expect(saves.at(-1)!.overlay.pages).toEqual([]);
  // Done has nothing left to save.
  button('Done').click();
  flushSync();
  expect(actions).toHaveLength(4);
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
  const last = actions.at(-1) as Action & { type: 'SaveOverlay' };
  expect(last.overlay.pages[0]!.strokes).toHaveLength(2);
  // The core's snapshot with the first save, then the second: what is shown stays the newest.
  props.viewer = viewerOf({ overlay: (actions[0] as Action & { type: 'SaveOverlay' }).overlay });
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
