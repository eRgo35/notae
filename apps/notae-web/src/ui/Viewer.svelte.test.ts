// The line-by-line view, as LineByLineTest.kt tests it: pdf.js documents are fakes, opened when the test says so.
import { flushSync, mount, tick, unmount } from 'svelte';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { page } from 'vitest/browser';
import golden from '../lib/core/golden-library.json';
import type { PDFDocumentProxy } from 'pdfjs-dist';
import type { Action, LayoutPrefs, Snapshot, Viewer as ViewerState } from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
import '../look.css';
import LinePages from './LinePages.svelte';
import Viewer from './Viewer.svelte';

const CHANT = '.notae/notation/aa/chant.pdf';
const MODERN = '.notae/notation/aa/modern.pdf';

const files = vi.hoisted(() => ({ open: null as unknown as (path: string) => Promise<unknown> }));
vi.mock('../lib/pdf', async (original) => ({
  ...(await original<typeof import('../lib/pdf')>()),
  openScore: (_dir: string, path: string) => files.open(path),
}));

/** A document of [count] pages [w]×[h] points, black when drawn. */
function fake(path: string, count: number, w: number, h: number) {
  const doc = {
    path,
    numPages: count,
    closed: false,
    getPage: async () => ({
      getViewport: ({ scale }: { scale: number }) => ({ width: w * scale, height: h * scale }),
      render: ({ canvas }: { canvas: HTMLCanvasElement }) => {
        canvas.getContext('2d')?.fillRect(0, 0, canvas.width, canvas.height);
        return { promise: Promise.resolve(), cancel: () => {} };
      },
      cleanup: () => {},
    }),
    loadingTask: {
      destroy: async () => {
        doc.closed = true;
      },
    },
  };
  return doc;
}

let opened: ReturnType<typeof fake>[] = [];
/** What opening the file at a path waits for. */
let hold: (path: string) => Promise<void> | void;
/** The lines in each notation file. */
let lineCount: number;

const row = (golden as Snapshot).rows[0]!;
const viewerOf = (more: Partial<ViewerState> = {}): ViewerState => ({
  uri: '',
  row,
  set_id: null,
  set_name: null,
  has_previous: false,
  has_next: false,
  set_position: null,
  show_hint: false,
  overlay: null,
  content_changed: false,
  modern_from_page: null,
  chant_pages: null,
  modern_pages: null,
  notes: { chant: CHANT, modern: MODERN },
  ...more,
});
const layoutOf = (more: Partial<LayoutPrefs> = {}): LayoutPrefs => ({
  ...(golden as Snapshot).layout,
  viewer_layout: 'Pages',
  viewer_pages: 'One',
  viewer_notation: 'Chant',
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

const text = (selector: string) => document.querySelector(selector)?.textContent?.trim() ?? null;
const bar = () => text('.bar p');
const labels = () =>
  [...document.querySelectorAll('[role=img]')].map((image) => image.getAttribute('aria-label'));
const lineSwitch = () => document.querySelector<HTMLInputElement>('dialog [role=switch]');
const notations = () =>
  [...document.querySelectorAll('[aria-labelledby=view-notation] button')].map(
    (button) =>
      `${button.textContent?.trim()}${button.getAttribute('aria-pressed') === 'true' ? '*' : ''}`,
  );
const onPage = (number: number) =>
  vi.waitFor(() => expect(labels()).toEqual([`Page ${number} of 6`]));
const onLines = () => vi.waitFor(() => expect(labels()).toContain('Line 2 of 40'));
const key = (name: string) =>
  window.dispatchEvent(new KeyboardEvent('keydown', { key: name, cancelable: true }));
const scroller = () => document.querySelector('[role=img]')!.parentElement!;
/** Lets what was started settle. */
const settled = async () => {
  await tick();
  await new Promise((resolve) => setTimeout(resolve, 60));
};

async function toggle(): Promise<void> {
  await vi.waitFor(() => expect(lineSwitch()).not.toBeNull());
  lineSwitch()!.click();
  flushSync();
}

beforeEach(async () => {
  setLanguage('en');
  await page.viewport(1000, 800);
  opened = [];
  actions = [];
  hold = () => {};
  lineCount = 40;
  files.open = async (path) => {
    await hold(path);
    const doc = path.startsWith('.notae/')
      ? fake(path, lineCount, 520, 78)
      : fake(path, 6, 595, 842);
    opened.push(doc);
    return doc;
  };
});

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
});

test('the switch shows only when the library has a file, off for each score', async () => {
  const props = show(viewerOf({ notes: null }));
  await onPage(1);
  expect(lineSwitch()).toBeNull();
  props.viewer = viewerOf({ notes: { chant: null, modern: null } });
  await settled();
  expect(lineSwitch()).toBeNull();

  props.viewer = viewerOf();
  await vi.waitFor(() => expect(lineSwitch()?.checked).toBe(false));
  await toggle();
  await onLines();
  expect(lineSwitch()?.checked).toBe(true);
  const other = { ...row, note_key: 'other', relative_path: 'other.pdf' };
  props.viewer = viewerOf({ row: other });
  await onPage(1);
  expect(lineSwitch()?.checked).toBe(false);
  props.viewer = viewerOf();
  await settled();
  await onPage(1);
  expect(lineSwitch()?.checked).toBe(false);
});

test('the lines follow the notation choice', async () => {
  const split = { modern_from_page: 3 };
  const props = show(viewerOf(split));
  await toggle();
  await onLines();
  const lines = () => opened.filter((doc) => doc.path.startsWith('.notae/')).map((doc) => doc.path);
  expect(lines()).toEqual([CHANT]);
  expect(bar()).toBe('Chant');
  props.layout = layoutOf({ viewer_notation: 'Modern' });
  await vi.waitFor(() => expect(bar()).toBe('Modern'));
  expect(lines()).toEqual([CHANT, MODERN]);
  props.layout = layoutOf({ viewer_notation: 'All' });
  await vi.waitFor(() => expect(lines()).toEqual([CHANT, MODERN, CHANT]));
  await vi.waitFor(() => expect(bar()).toBe('Chant'));
  // The only file there is, whatever is picked.
  props.viewer = viewerOf({ ...split, notes: { chant: null, modern: MODERN } });
  await vi.waitFor(() => expect(bar()).toBe('Modern'));
});

test('both files offer Chant and Modern while the view is on', async () => {
  const props = show();
  await onPage(1);
  // No page sets and no split: with the view off there is nothing to choose.
  expect(notations()).toEqual([]);
  await toggle();
  await onLines();
  expect(notations()).toEqual(['Chant*', 'Modern']);
  document.querySelectorAll<HTMLElement>('[aria-labelledby=view-notation] button')[1]!.click();
  expect(actions).toEqual([{ type: 'SetViewerNotation', notation: 'Modern' }]);
  props.layout = layoutOf({ viewer_notation: 'Modern' });
  await vi.waitFor(() => expect(notations()).toEqual(['Chant', 'Modern*']));
  // All pages, picked in another score, shows the chant and says so.
  props.layout = layoutOf({ viewer_notation: 'All' });
  await vi.waitFor(() => expect(notations()).toEqual(['Chant*', 'Modern']));
  props.viewer = viewerOf({ notes: { chant: CHANT, modern: null } });
  await vi.waitFor(() => expect(notations()).toEqual([]));
});

test('the menu hides the page choices while the view is on', async () => {
  show();
  await onPage(1);
  const groups = () => [...document.querySelectorAll('dialog h2')].map((h) => h.textContent);
  expect(groups()).toEqual(['Layout', 'On screen', 'Scale']);
  await toggle();
  await onLines();
  expect(groups()).toEqual(['Notation']);
  await toggle();
  await onPage(1);
  expect(groups()).toEqual(['Layout', 'On screen', 'Scale']);
});

test('a choice made before the last one is stored keeps it', async () => {
  show(viewerOf({ notes: null }));
  const choose = (name: string) =>
    [...document.querySelectorAll<HTMLButtonElement>('dialog .choice')]
      .find((button) => button.textContent?.trim() === name)!
      .click();
  // The layout stays as it was: the core has not answered yet.
  choose('Scroll');
  choose('2 pages');
  choose('Fit width');
  expect(actions.filter((action) => action.type === 'SetViewerLook').at(-1)).toEqual({
    type: 'SetViewerLook',
    layout: 'Scroll',
    pages: 'Two',
    scale: { type: 'FitWidth' },
  });
});

test('a missing, broken or empty file leaves the PDF, and says so', async () => {
  show();
  await onPage(1);
  key('PageDown');
  await onPage(2);
  for (const broken of ['missing', 'empty']) {
    hold = (path) => {
      if (path === CHANT && broken === 'missing') throw new Error('not found');
    };
    lineCount = broken === 'empty' ? 0 : 40;
    await toggle();
    await vi.waitFor(() => expect(text('.cue'), broken).toBe('Line by line could not be opened'));
    await onPage(2);
    expect(lineSwitch()?.checked).toBe(false);
    await vi.waitFor(() => expect(text('.cue')).toBe(''), { timeout: 3000 });
  }
  // The empty file was opened, and is closed.
  expect(opened.map((doc) => doc.closed)).toEqual([false, true]);
});

test('a failure of a file no longer wanted changes nothing', async () => {
  const other = { ...row, note_key: 'other', relative_path: 'other.pdf' };
  for (const then of ['notation', 'off', 'score'] as const) {
    let fail = () => {};
    hold = (path) =>
      path === CHANT
        ? new Promise((_, reject) => (fail = () => reject(new Error('late'))))
        : undefined;
    const props = show();
    await onPage(1);
    await toggle();
    await settled();
    if (then === 'notation') props.layout = layoutOf({ viewer_notation: 'Modern' });
    if (then === 'off') await toggle();
    if (then === 'score') props.viewer = viewerOf({ row: other });
    await settled();
    fail();
    await settled();
    expect(text('.cue'), then).toBe('');
    expect(lineSwitch()?.checked, then).toBe(then === 'notation');
    if (then === 'notation') await onLines();
    else await onPage(1);
    void unmount(shown!);
    shown = null;
    document.body.replaceChildren();
  }
});

test('a file is open only while its lines show, also one that opens late', async () => {
  const props = show();
  await onPage(1);
  expect(opened).toHaveLength(1);
  await toggle();
  await onLines();
  expect(opened.map((doc) => doc.closed)).toEqual([false, false]);
  await toggle();
  await onPage(1);
  expect(opened.map((doc) => doc.closed)).toEqual([false, true]);

  let arrive = () => {};
  hold = (path) => (path === CHANT ? new Promise((resolve) => (arrive = resolve)) : undefined);
  await toggle();
  await settled();
  props.layout = layoutOf({ viewer_notation: 'Modern' });
  flushSync();
  arrive();
  await onLines();
  await settled();
  expect(
    opened
      .slice(2)
      .map((doc) => [doc.path, doc.closed])
      .sort(),
  ).toEqual([
    [CHANT, true],
    [MODERN, false],
  ]);
});

test('leaving goes back to the PDF page, also after another notation', async () => {
  const props = show();
  await onPage(1);
  key('PageDown');
  key('PageDown');
  await onPage(3);
  await toggle();
  await onLines();
  key('PageDown');
  props.layout = layoutOf({ viewer_notation: 'Modern' });
  await vi.waitFor(() => expect(bar()).toBe('Modern'));
  await onLines();
  await toggle();
  await onPage(3);
  expect(bar()).toBe('3 / 6');
});

test('a turn scrolls most of a window, and past the ends opens the neighbours', async () => {
  show(viewerOf({ set_id: 's', has_next: true, has_previous: true }));
  await toggle();
  await onLines();
  await vi.waitFor(() => expect(scroller().scrollHeight).toBeGreaterThan(3000));
  key('PageDown');
  expect(scroller().scrollTop).toBeCloseTo(scroller().clientHeight * 0.85, -1);
  key('ArrowLeft');
  expect(scroller().scrollTop).toBe(0);
  expect(actions).toEqual([]);
  key('PageUp');
  expect(actions).toEqual([{ type: 'ViewerPrevious' }]);
  scroller().scrollTop = scroller().scrollHeight;
  key('PageDown');
  expect(actions).toEqual([{ type: 'ViewerPrevious' }, { type: 'ViewerNext' }]);
});

test('lines stack without gaps, at most 900 px wide, drawn only near the window', async () => {
  show();
  await toggle();
  await onLines();
  const boxes = () =>
    [...document.querySelectorAll('[role=img]')].map((line) => line.getBoundingClientRect());
  await vi.waitFor(() => expect(boxes()[0]?.width).toBe(900));
  expect(boxes()).toHaveLength(40);
  expect(boxes()[0]!.height).toBeCloseTo((900 * 78) / 520);
  for (let i = 1; i < 40; i++) expect(boxes()[i]!.top).toBeCloseTo(boxes()[i - 1]!.bottom);
  expect(boxes()[0]!.left).toBeCloseTo((scroller().clientWidth - 900) / 2);
  expect(getComputedStyle(scroller()).backgroundColor).toBe('rgb(255, 255, 255)');

  const drawn = () =>
    [...document.querySelectorAll('canvas')].flatMap((canvas, i) => (canvas.width > 0 ? [i] : []));
  await vi.waitFor(() => expect(drawn()).toContain(0));
  expect(drawn().length).toBeLessThan(15);
  scroller().scrollTop = scroller().scrollHeight;
  await vi.waitFor(() => expect(drawn()).toContain(39));
  // Those far above gave their memory back.
  await vi.waitFor(() => expect(drawn()).not.toContain(0));
  expect(drawn().length).toBeLessThan(15);
});

test('the line being read stays when the window turns and when the view comes back', async () => {
  show();
  await toggle();
  await onLines();
  await vi.waitFor(() => expect(scroller().scrollHeight).toBeGreaterThan(3000));
  const top = () => {
    const at = scroller().getBoundingClientRect().top;
    return [...document.querySelectorAll('[role=img]')].findIndex(
      (line) => line.getBoundingClientRect().bottom > at + 1,
    );
  };
  scroller().scrollTop = (scroller().children[20] as HTMLElement).offsetTop;
  await settled();
  await page.viewport(500, 900);
  await vi.waitFor(() =>
    expect(document.querySelector('[role=img]')!.getBoundingClientRect().width).toBeLessThan(501),
  );
  await vi.waitFor(() => expect(top()).toBe(20));
  await toggle();
  await onPage(1);
  await toggle();
  await onLines();
  await vi.waitFor(() => expect(top()).toBe(20));
});

test('scrolling tells the line only when it changes, without measuring every line', async () => {
  const told: number[] = [];
  const target = document.body.appendChild(document.createElement('div'));
  target.style.cssText = 'position: relative; height: 600px';
  shown = mount(LinePages, {
    target,
    props: {
      doc: fake(CHANT, 500, 520, 78) as unknown as PDFDocumentProxy,
      sizes: Array.from({ length: 500 }, () => ({ w: 520, h: 78 })),
      start: 0,
      onLine: (line: number) => void told.push(line),
      onBeyond: () => {},
    },
  });
  await vi.waitFor(() => expect(labels()).toHaveLength(500));
  await settled();
  const list = scroller();
  const scrollTo = async (top: number) => {
    const scrolled = new Promise((resolve) =>
      list.addEventListener('scroll', resolve, { once: true }),
    );
    list.scrollTop = top;
    await scrolled;
  };
  const lineTop = (line: number) => (list.children[line] as HTMLElement).offsetTop;
  const within = lineTop(300);
  const last = list.scrollHeight;

  const measured = vi.spyOn(HTMLElement.prototype, 'offsetTop', 'get');
  await scrollTo(10);
  await scrollTo(20);
  expect(told).toEqual([]);
  await scrollTo(within);
  await scrollTo(within + 10);
  await scrollTo(within + 20);
  expect(told).toEqual([300]);
  await scrollTo(0);
  expect(told).toEqual([300, 0]);
  expect(measured.mock.calls.length).toBeLessThan(100);
  measured.mockRestore();
  await scrollTo(last);
  expect(told.at(-1)).toBeGreaterThan(490);
});

test('the same failure again is said again, and stays its whole time', async () => {
  show();
  await onPage(1);
  hold = (path) => {
    if (path === CHANT) throw new Error('not found');
  };
  const said: string[] = [];
  const observer = new MutationObserver((records) => {
    for (const node of records.flatMap((record) => [...record.addedNodes]))
      if (node.textContent) said.push(node.textContent);
  });
  observer.observe(document.querySelector('.cue')!, { childList: true });
  await toggle();
  await vi.waitFor(() => expect(text('.cue')).not.toBe(''));
  await new Promise((resolve) => setTimeout(resolve, 900));
  const again = performance.now();
  await toggle();
  await vi.waitFor(() => expect(text('.cue')).toBe(''), { timeout: 4000, interval: 20 });
  observer.disconnect();
  expect(performance.now() - again).toBeGreaterThan(1750);
  expect(said).toEqual(Array(2).fill('Line by line could not be opened'));
});
