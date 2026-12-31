// Notes on bars in the line-by-line view (#215): pdf.js documents and the bar map file are fakes.
import { flushSync, mount, tick, unmount } from 'svelte';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { page } from 'vitest/browser';
import golden from '../lib/core/golden-library.json';
import type { Action, LayoutPrefs, Snapshot, Viewer as ViewerState } from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
import '../look.css';
import Viewer from './Viewer.svelte';

const LINES = '.notae/notation/cc/modern-165.pdf';
const BARS = '.notae/notation/cc/modern-165.bars.json';
/** Four lines: words, then bars 1–3, 3–4, 5. */
const MAP = {
  lines: [
    [],
    [
      { bar: 1, from: 0.1, to: 0.3 },
      { bar: 2, from: 0.3, to: 0.6 },
      { bar: 3, from: 0.6, to: 1 },
    ],
    [
      { bar: 3, from: 0.05, to: 0.4 },
      { bar: 4, from: 0.4, to: 1 },
    ],
    [{ bar: 5, from: 0.05, to: 1 }],
  ],
};

const files = vi.hoisted(() => ({
  bars: null as string | null,
  read: [] as string[],
}));
vi.mock('../lib/pdf', async (original) => ({
  ...(await original<typeof import('../lib/pdf')>()),
  openScore: async (_dir: string, path: string) => fake(path.startsWith('.notae/') ? 40 : 6),
  scoreFile: async (_dir: string, path: string) => {
    files.read.push(path);
    if (files.bars === null) throw new Error('not found');
    return new File([files.bars], 'bars.json');
  },
}));

/** A document of [count] pages: lines 165 mm wide and 30 mm high, or A4 pages. */
function fake(count: number) {
  const w = count === 40 ? (172 * 72) / 25.4 : 595;
  const h = count === 40 ? (30 * 72) / 25.4 : 842;
  return {
    numPages: count,
    getPage: async () => ({
      getViewport: ({ scale }: { scale: number }) => ({ width: w * scale, height: h * scale }),
      render: () => ({ promise: Promise.resolve(), cancel: () => {} }),
      cleanup: () => {},
    }),
    loadingTask: { destroy: async () => {} },
  };
}

const row = (golden as Snapshot).rows[0]!;
const NOTES = [
  { bar: 2, text: 'breathe', modified: Date.UTC(2026, 11, 3, 12) },
  { bar: 4, text: 'softer', modified: Date.UTC(2026, 11, 5, 12) },
];
const viewerOf = (more: Partial<ViewerState> = {}): ViewerState => ({
  uri: '',
  row,
  set_id: null,
  set_name: null,
  has_previous: false,
  has_next: false,
  set_position: null,
  set_has_lines: false,
  show_hint: false,
  overlay: null,
  overlay_set_only: false,
  content_changed: false,
  modern_from_page: null,
  versions: [],
  notes: { by_version: [[{ width_mm: 165, path: LINES, bars: BARS, first_page: 416_500_000 }]] },
  bar_notes: NOTES,
  ...more,
});
const layoutOf = (more: Partial<LayoutPrefs> = {}): LayoutPrefs => ({
  ...(golden as Snapshot).layout,
  viewer_layout: 'Pages',
  viewer_pages: 'One',
  viewer_version: null,
  native_notation: true,
  notation_size: 100,
  ...more,
});

let shown: ReturnType<typeof mount> | null = null;
let actions: Action[] = [];

function show(viewer = viewerOf(), layout = layoutOf()) {
  const props = $state({
    viewer,
    layout,
    dir: 'g1',
    send: (action: Action) => void actions.push(action),
    onLibrary: () => {},
  });
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(Viewer, { target, props });
  return props;
}

const button = (name: string) =>
  [...document.querySelectorAll<HTMLButtonElement>('button')].find(
    (b) => (b.getAttribute('aria-label') ?? b.textContent?.trim()) === name,
  );
const lineImages = () => [...document.querySelectorAll<HTMLElement>('[role=img]')];
const markers = () => [...document.querySelectorAll<HTMLButtonElement>('button.bar-mark')];
const openDialog = () => document.querySelector<HTMLDialogElement>('dialog[open]');
const onLines = () => vi.waitFor(() => expect(lineImages().length).toBe(40));
const ready = async () => {
  await onLines();
  await vi.waitFor(() => expect(button('Notes · 2')).toBeDefined());
};

/** Where on line [line] a point [x] across its page is, on screen. */
function at(line: number, x: number): { clientX: number; clientY: number } {
  const box = lineImages()[line]!.getBoundingClientRect();
  return { clientX: box.left + x * box.width, clientY: box.top + box.height / 2 };
}
function click(line: number, x: number): void {
  lineImages()[line]!.dispatchEvent(
    new MouseEvent('click', { bubbles: true, cancelable: true, ...at(line, x) }),
  );
}

beforeEach(async () => {
  setLanguage('en');
  await page.viewport(1000, 800);
  actions = [];
  files.bars = JSON.stringify(MAP);
  files.read = [];
});

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
});

test('Note and Notes show only with the bar map of the drawing shown', async () => {
  show();
  await ready();
  expect(files.read).toEqual([BARS]);
  expect(button('Note')).toBeDefined();
});

test('without a bar map, with a missing or a malformed one, nothing changes', async () => {
  for (const [bars, text] of [
    [null, JSON.stringify(MAP)],
    [BARS, null],
    [BARS, '{"lines": [[{"bar": "one"}]]}'],
  ] as const) {
    files.bars = text;
    show(
      viewerOf({
        notes: { by_version: [[{ width_mm: 165, path: LINES, bars, first_page: 416_500_000 }]] },
      }),
    );
    await onLines();
    await new Promise((resolve) => setTimeout(resolve, 100));
    expect(button('Note')).toBeUndefined();
    expect(button('Notes · 2')).toBeUndefined();
    expect(markers()).toEqual([]);
    void unmount(shown!);
    shown = null;
    document.body.replaceChildren();
  }
});

test('the PDF pages have no Note or Notes', async () => {
  show(viewerOf(), layoutOf({ native_notation: false }));
  await vi.waitFor(() => expect(lineImages().length).toBe(1));
  await new Promise((resolve) => setTimeout(resolve, 100));
  expect(button('Note')).toBeUndefined();
  expect(button('Notes · 2')).toBeUndefined();
});

test('each note has a numbered marker over the middle of its bar, at the top of its first line', async () => {
  show();
  await ready();
  await vi.waitFor(() => expect(markers().length).toBe(2));
  const [first, second] = markers();
  expect(first!.textContent?.trim()).toBe('1');
  expect(first!.getAttribute('aria-label')).toBe('Note 1, bar 2');
  expect(second!.getAttribute('aria-label')).toBe('Note 2, bar 4');
  const middle = (mark: HTMLElement) => {
    const box = mark.getBoundingClientRect();
    return box.left + box.width / 2;
  };
  const line1 = lineImages()[1]!.getBoundingClientRect();
  const line2 = lineImages()[2]!.getBoundingClientRect();
  expect(middle(first!)).toBeCloseTo(line1.left + 0.45 * line1.width, 0);
  expect(first!.closest('.line')).toBe(lineImages()[1]!.closest('.line'));
  expect(middle(second!)).toBeCloseTo(line2.left + 0.7 * line2.width, 0);
  expect(Math.abs(first!.getBoundingClientRect().top - line1.top)).toBeLessThan(8);
});

test('Note, then a tap on a bar, writes a note on that bar; Note is for one tap', async () => {
  show();
  await ready();
  button('Note')!.click();
  flushSync();
  expect(button('Note')!.getAttribute('aria-pressed')).toBe('true');
  click(2, 0.2);
  await vi.waitFor(() => expect(openDialog()?.textContent).toContain('Note on bar 3'));
  expect(button('Note')!.getAttribute('aria-pressed')).toBe('false');
  const field = openDialog()!.querySelector('textarea')!;
  expect(field.value).toBe('');
  field.value = 'tempo';
  field.dispatchEvent(new Event('input'));
  openDialog()!.querySelector<HTMLButtonElement>('button[type=submit]')!.click();
  flushSync();
  expect(actions).toContainEqual({
    type: 'SaveBarNote',
    note_key: row.note_key,
    bar: 3,
    text: 'tempo',
  });
  await vi.waitFor(() => expect(openDialog()).toBeNull());
});

test('a bar with a note opens with its text; Cancel sends nothing; a tap without Note writes nothing', async () => {
  show();
  await ready();
  click(1, 0.45);
  await tick();
  expect(openDialog()).toBeNull();
  button('Note')!.click();
  flushSync();
  click(1, 0.45);
  await vi.waitFor(() => expect(openDialog()?.querySelector('textarea')?.value).toBe('breathe'));
  button('Cancel')!.click();
  flushSync();
  await vi.waitFor(() => expect(openDialog()).toBeNull());
  expect(actions.filter((a) => a.type === 'SaveBarNote')).toEqual([]);
});

test('holding a bar writes a note on it, without Note', async () => {
  show();
  await ready();
  const image = lineImages()[3]!;
  const point = at(3, 0.5);
  image.dispatchEvent(
    new PointerEvent('pointerdown', { bubbles: true, pointerId: 1, isPrimary: true, ...point }),
  );
  await new Promise((resolve) => setTimeout(resolve, 650));
  image.dispatchEvent(new PointerEvent('pointerup', { bubbles: true, pointerId: 1, ...point }));
  image.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, ...point }));
  await vi.waitFor(() => expect(openDialog()?.textContent).toContain('Note on bar 5'));
});

test('a short press is a tap, not a hold', async () => {
  show();
  await ready();
  const image = lineImages()[3]!;
  const point = at(3, 0.5);
  image.dispatchEvent(
    new PointerEvent('pointerdown', { bubbles: true, pointerId: 1, isPrimary: true, ...point }),
  );
  await new Promise((resolve) => setTimeout(resolve, 100));
  image.dispatchEvent(new PointerEvent('pointerup', { bubbles: true, pointerId: 1, ...point }));
  await new Promise((resolve) => setTimeout(resolve, 600));
  expect(openDialog()).toBeNull();
});

test('a marker shows its bar, text and date, with Edit and Delete', async () => {
  show();
  await ready();
  await vi.waitFor(() => expect(markers().length).toBe(2));
  markers()[1]!.click();
  await vi.waitFor(() => expect(openDialog()?.textContent).toContain('Bar 4'));
  expect(openDialog()!.textContent).toContain('softer');
  expect(openDialog()!.textContent).toContain(
    new Intl.DateTimeFormat('en', { dateStyle: 'short' }).format(NOTES[1]!.modified),
  );
  button('Edit note')!.click();
  await vi.waitFor(() => expect(openDialog()?.querySelector('textarea')?.value).toBe('softer'));
  button('Cancel')!.click();
  await vi.waitFor(() => expect(openDialog()).toBeNull());

  markers()[0]!.click();
  await vi.waitFor(() => expect(openDialog()?.textContent).toContain('Bar 2'));
  button('Delete')!.click();
  flushSync();
  expect(actions).toContainEqual({ type: 'DeleteBarNote', note_key: row.note_key, bar: 2 });
  await vi.waitFor(() => expect(openDialog()).toBeNull());
});

test('on a wide window Notes is a pane beside the lines; a note in it scrolls to its bar', async () => {
  show();
  await ready();
  button('Notes · 2')!.click();
  flushSync();
  const pane = document.querySelector<HTMLElement>('aside.bar-notes');
  expect(pane).not.toBeNull();
  expect(openDialog()).toBeNull();
  const items = [...pane!.querySelectorAll('li button')].map((b) =>
    b.textContent?.replace(/\s+/g, ' ').trim(),
  );
  expect(items).toEqual(['Bar 2 breathe', 'Bar 4 softer']);
  const column = lineImages()[0]!.closest('.lines') as HTMLElement;
  column.scrollTop = column.scrollHeight;
  pane!.querySelectorAll<HTMLButtonElement>('li button')[1]!.click();
  await vi.waitFor(() =>
    expect(column.scrollTop).toBe((lineImages()[2]!.closest('.line') as HTMLElement).offsetTop),
  );
  expect(document.querySelector('aside.bar-notes')).not.toBeNull();
  pane!.dispatchEvent(
    new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }),
  );
  flushSync();
  expect(document.querySelector('aside.bar-notes')).toBeNull();
});

test('on a narrow window Notes is a sheet, closed by a note in it', async () => {
  await page.viewport(400, 800);
  show();
  await ready();
  button('Notes · 2')!.click();
  await vi.waitFor(() => expect(openDialog()?.textContent).toContain('Notes on bars'));
  expect(document.querySelector('aside.bar-notes')).toBeNull();
  openDialog()!.querySelectorAll<HTMLButtonElement>('li button')[1]!.click();
  await vi.waitFor(() => expect(openDialog()).toBeNull());
});

test('a score without notes lists none and says how to add one', async () => {
  show(viewerOf({ bar_notes: [] }));
  await onLines();
  await vi.waitFor(() => expect(button('Notes · 0')).toBeDefined());
  button('Notes · 0')!.click();
  flushSync();
  expect(document.querySelector('aside.bar-notes')?.textContent).toContain('No notes yet');
  expect(markers()).toEqual([]);
});

test('in Polish', async () => {
  setLanguage('pl');
  show();
  await onLines();
  await vi.waitFor(() => expect(button('Notatki · 2')).toBeDefined());
  expect(button('Notatka')).toBeDefined();
  await vi.waitFor(() =>
    expect(markers()[0]?.getAttribute('aria-label')).toBe('Notatka 1, takt 2'),
  );
});
