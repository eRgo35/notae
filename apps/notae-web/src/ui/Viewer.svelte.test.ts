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
/** A library from before widths: one drawing of each kind. */
const old = (path: string) => [
  { width_mm: null, path, bars: null, first_page: path === CHANT ? 200_000_000 : 400_000_000 },
];
/** A kind drawn at every width. */
const WIDTHS = [60, 120, 180, 270];
const widths = (kind: string) =>
  WIDTHS.map((width_mm) => ({
    width_mm,
    path: `.notae/notation/bb/${kind}-${width_mm}.pdf`,
    bars: null,
    first_page: (kind === 'chant' ? 200_000_000 : 400_000_000) + width_mm * 100_000,
  }));

const files = vi.hoisted(() => ({ open: null as unknown as (path: string) => Promise<unknown> }));
vi.mock('../lib/pdf', async (original) => ({
  ...(await original<typeof import('../lib/pdf')>()),
  openScore: (_dir: string, path: string) => files.open(path),
}));

/** Points for [mm] millimetres. */
const points = (mm: number) => (mm * 72) / 25.4;
/** A drawing's page as `notae build` makes it: its width and 3.5 mm on each side; 520 points for an old one. */
const drawnWidth = (path: string) => {
  const width = /-(\d+)\.pdf$/.exec(path)?.[1];
  return width === undefined ? 520 : points(Number(width) + 7);
};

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
        rendering++;
        const done = Promise.resolve(renderHold(canvas.width)).finally(() => rendering--);
        return { promise: done, cancel: () => {} };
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
/** What each page's render waits for, by the canvas's width in pixels; and the renders not done yet. */
let renderHold: (width: number) => Promise<void> | void;
let rendering = 0;
/** What opening the file at a path waits for. */
let hold: (path: string) => Promise<void> | void;
/** The lines in each notation file. */
let lineCount: number;
/** Each notation file's page width in points. */
let notationWidth: (path: string) => number;

const row = (golden as Snapshot).rows[0]!;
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
  notes: { by_version: [old(CHANT), old(MODERN)] },
  bar_notes: [],
  ...more,
});
const layoutOf = (more: Partial<LayoutPrefs> = {}): LayoutPrefs => ({
  ...(golden as Snapshot).layout,
  viewer_layout: 'Pages',
  viewer_pages: 'One',
  viewer_version: null,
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
/** Three versions of every page: the first shows the chant line by line, the others the modern. */
const VERSIONS = {
  versions: (['Chant', 'Modern', 'Named'] as const).map((type) => ({
    name: type === 'Named' ? { type, name: 'Organ' } : { type },
    pages: [{ from: 1, to: 6 }],
  })),
};
const named = (name: string) => ({ viewer_version: { type: 'Named', name } as const });
const ALL = { viewer_version: { type: 'All' } as const };
const versionButtons = () =>
  document.querySelectorAll<HTMLElement>('[aria-labelledby=view-version] button');
const versions = () =>
  [...versionButtons()].map(
    (button) =>
      `${button.textContent?.trim()}${button.getAttribute('aria-pressed') === 'true' ? '*' : ''}`,
  );
const onPage = (number: number) =>
  vi.waitFor(() => expect(labels()).toEqual([`Page ${number} of 6`]));
const onLines = () => vi.waitFor(() => expect(labels()).toContain('Line 2 of 40'));
const key = (name: string) =>
  window.dispatchEvent(new KeyboardEvent('keydown', { key: name, cancelable: true }));
const scroller = () => document.querySelector('[role=img]')!.closest<HTMLElement>('.lines')!;
const lineAt = (line: number) => scroller().querySelectorAll<HTMLElement>('.line')[line]!;
const lineBox = () => document.querySelector('[role=img]')!.getBoundingClientRect();
const stepper = (name: string) =>
  document.querySelector<HTMLButtonElement>(`dialog button[aria-label="${name}"]`);
const sizeValue = () => text('dialog .stepper output');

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
  renderHold = () => {};
  rendering = 0;
  lineCount = 40;
  notationWidth = drawnWidth;
  files.open = async (path) => {
    await hold(path);
    const doc = path.startsWith('.notae/')
      ? fake(path, lineCount, notationWidth(path), 78)
      : fake(path, 6, 595, 842);
    opened.push(doc);
    return doc;
  };
});

afterEach(() => {
  darkSpy?.mockRestore();
  darkSpy = null;
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
});

test('the switch shows only when the library has a file, off for each score', async () => {
  const props = show(viewerOf({ notes: null }));
  await onPage(1);
  expect(lineSwitch()).toBeNull();
  props.viewer = viewerOf({ notes: { by_version: [] } });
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

const notationFiles = () =>
  opened.filter((doc) => doc.path.startsWith('.notae/')).map((doc) => doc.path);

test('the first version shows the chant line by line, the second the modern, the third its pages, All pages both', async () => {
  const props = show(viewerOf(VERSIONS));
  await toggle();
  await onLines();
  expect(notationFiles()).toEqual([CHANT]);
  expect(bar()).toBe('Chant');
  props.layout = layoutOf(named('Modern'));
  await vi.waitFor(() => expect(bar()).toBe('Modern'));
  expect(notationFiles()).toEqual([CHANT, MODERN]);
  // A version no drawing stands for shows its pages, also with the view on.
  props.layout = layoutOf(named('Organ'));
  await onPage(1);
  expect(bar()).toBe('Organ · 1 / 6');
  expect(lineSwitch()).toBeNull();
  expect(opened.filter((doc) => doc.path.startsWith('.notae/')).every((doc) => doc.closed)).toBe(
    true,
  );
  props.layout = layoutOf(ALL);
  await vi.waitFor(() => expect(notationFiles()).toEqual([CHANT, MODERN, CHANT, MODERN]));
  await vi.waitFor(() => expect(bar()).toBe('All pages'));
  await vi.waitFor(() => expect(labels()).toHaveLength(80));
  // The only file there is stands for the first version alone.
  props.layout = layoutOf(named('Chant'));
  props.viewer = viewerOf({ ...VERSIONS, notes: { by_version: [old(MODERN)] } });
  await vi.waitFor(() => expect(bar()).toBe('Chant'));
  expect(notationFiles().at(-1)).toBe(MODERN);
  props.layout = layoutOf(named('Modern'));
  await onPage(1);
  expect(bar()).toBe('Modern · 1 / 6');
});

test('#132: a scan of a score drawn once shows its pages, also with Native notation on', async () => {
  const scan = {
    versions: ['Cyfrowa', 'Skan'].map((name) => ({
      name: { type: 'Named' as const, name },
      pages: [{ from: 1, to: 6 }],
    })),
    notes: { by_version: [old(CHANT)] },
  };
  show(viewerOf(scan), layoutOf({ native_notation: true, ...named('Skan') }));
  await onPage(1);
  await settled();
  expect(notationFiles()).toEqual([]);
  expect(bar()).toBe('Skan · 1 / 6');
});

test('#131: a drawing much wider than its width is not used: the next that fits is, else the PDF', async () => {
  notationWidth = (path) => (path.endsWith('-120.pdf') ? points(400) : drawnWidth(path));
  const props = show(
    viewerOf({ notes: { by_version: [widths('chant')] } }),
    layoutOf({ notation_size: 100 }),
  );
  await toggle();
  await onLines();
  // 1000 px less the margins is 151.1 mm: the 120 mm drawing, too wide, then the 60 mm one.
  expect(notationFiles()).toEqual([
    '.notae/notation/bb/chant-120.pdf',
    '.notae/notation/bb/chant-60.pdf',
  ]);
  await vi.waitFor(() => expect(opened.map((doc) => doc.closed)).toEqual([false, true, false]));

  notationWidth = () => points(1470);
  const other = { ...row, note_key: 'other', relative_path: 'other.pdf' };
  props.viewer = viewerOf({ row: other, notes: { by_version: [widths('modern')] } });
  await onPage(1);
  await toggle();
  await vi.waitFor(() => expect(notationFiles().length).toBe(6));
  await settled();
  expect(notationFiles().slice(2)).toEqual(
    [120, 60, 180, 270].map((width) => `.notae/notation/bb/modern-${width}.pdf`),
  );
  await onPage(1);
  expect(opened.filter((doc) => doc.path.startsWith('.notae/')).every((doc) => doc.closed)).toBe(
    true,
  );
  expect(lineSwitch()).toBeNull();
});

test('#133: a page wider than its lines is shown whole at the notation size, centred', async () => {
  notationWidth = (path) => (path.endsWith('-120.pdf') ? points(145) : drawnWidth(path));
  show(viewerOf({ notes: { by_version: [widths('chant')] } }), layoutOf({ notation_size: 100 }));
  await toggle();
  await onLines();
  expect(notationFiles()).toEqual(['.notae/notation/bb/chant-120.pdf']);
  await vi.waitFor(() => expect(lineBox().width).toBeCloseTo(145 / 0.15875, 0));
  const box = scroller().getBoundingClientRect();
  expect(lineBox().left - box.left).toBeCloseTo(
    box.left + scroller().clientWidth - lineBox().right,
    0,
  );
});

test('a score with fewer than two versions shows the chant line by line, with no choice', async () => {
  const props = show(viewerOf(), layoutOf(named('Modern')));
  await toggle();
  await onLines();
  expect(notationFiles()).toEqual([CHANT]);
  expect(bar()).toBeNull();
  expect(versions()).toEqual([]);
  props.viewer = viewerOf({ notes: { by_version: [old(MODERN)] } });
  await vi.waitFor(() => expect(notationFiles()).toEqual([CHANT, MODERN]));
});

test('the menu offers the versions, then All pages, and sends the one picked', async () => {
  const props = show(viewerOf(VERSIONS));
  await onPage(1);
  expect(versions()).toEqual(['Chant*', 'Modern', 'Organ', 'All pages']);
  expect(bar()).toBe('Chant · 1 / 6');
  versionButtons()[2]!.click();
  versionButtons()[3]!.click();
  expect(actions).toEqual([
    { type: 'SetViewerVersion', choice: { type: 'Named', name: 'Organ' } },
    { type: 'SetViewerVersion', choice: { type: 'All' } },
  ]);
  props.layout = layoutOf(named('Organ'));
  await vi.waitFor(() => expect(versions()).toEqual(['Chant', 'Modern', 'Organ*', 'All pages']));
  expect(bar()).toBe('Organ · 1 / 6');
  props.layout = layoutOf(ALL);
  await vi.waitFor(() => expect(versions()).toEqual(['Chant', 'Modern', 'Organ', 'All pages*']));
  expect(bar()).toBe('All pages · 1 / 6');
  // A name this score does not have opens its first version.
  props.layout = layoutOf(named('Skan'));
  await vi.waitFor(() => expect(versions()).toEqual(['Chant*', 'Modern', 'Organ', 'All pages']));
  expect(bar()).toBe('Chant · 1 / 6');
  // The old split names its versions with the app's words, which a choice matches.
  props.layout = layoutOf(named('Modern'));
  props.viewer = viewerOf({ modern_from_page: 3 });
  await vi.waitFor(() => expect(versions()).toEqual(['Chant', 'Modern*', 'All pages']));
  expect(bar()).toBe('Modern · 1 / 4');
  // Fewer than two versions: the whole PDF, with no choice and no name.
  props.viewer = viewerOf({ versions: [VERSIONS.versions[2]!] });
  await vi.waitFor(() => expect(versions()).toEqual([]));
  expect(bar()).toBe('1 / 6');
});

test('the menu hides the page choices while the view is on', async () => {
  show(viewerOf(VERSIONS));
  await onPage(1);
  const groups = () => [...document.querySelectorAll('dialog h2')].map((h) => h.textContent);
  expect(groups()).toEqual(['Version', 'Layout', 'On screen', 'Scale']);
  await toggle();
  await onLines();
  expect(groups()).toEqual(['Version']);
  expect(versions()).toEqual(['Chant*', 'Modern', 'Organ', 'All pages']);
  await toggle();
  await onPage(1);
  expect(groups()).toEqual(['Version', 'Layout', 'On screen', 'Scale']);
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
  for (const then of ['version', 'off', 'score'] as const) {
    let fail = () => {};
    hold = (path) =>
      path === CHANT
        ? new Promise((_, reject) => (fail = () => reject(new Error('late'))))
        : undefined;
    const props = show(viewerOf(VERSIONS));
    await onPage(1);
    await toggle();
    await settled();
    if (then === 'version') props.layout = layoutOf(named('Modern'));
    if (then === 'off') await toggle();
    if (then === 'score') props.viewer = viewerOf({ row: other });
    await settled();
    fail();
    await settled();
    expect(text('.cue'), then).toBe('');
    expect(lineSwitch()?.checked, then).toBe(then === 'version');
    if (then === 'version') await onLines();
    else await onPage(1);
    void unmount(shown!);
    shown = null;
    document.body.replaceChildren();
  }
});

test('a file is open only while its lines show, also one that opens late', async () => {
  const props = show(viewerOf(VERSIONS));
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
  props.layout = layoutOf(named('Modern'));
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

test('leaving goes back to the PDF page, and after another version to its first', async () => {
  const props = show(viewerOf(VERSIONS));
  await onPage(1);
  key('PageDown');
  key('PageDown');
  await onPage(3);
  await toggle();
  await onLines();
  key('PageDown');
  await toggle();
  await onPage(3);
  expect(bar()).toBe('Chant · 3 / 6');
  await toggle();
  await onLines();
  props.layout = layoutOf(named('Modern'));
  await vi.waitFor(() => expect(bar()).toBe('Modern'));
  await onLines();
  await toggle();
  await onPage(1);
  expect(bar()).toBe('Modern · 1 / 6');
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
  // No sheet of paper: the lines lie on the app's background.
  expect(getComputedStyle(scroller()).backgroundColor).toBe(
    getComputedStyle(document.body).backgroundColor,
  );

  const drawn = () =>
    // Each line's own canvas, not the cover a big page's preview is drawn on.
    [...document.querySelectorAll<HTMLCanvasElement>('canvas:not(.cover)')].flatMap((canvas, i) =>
      canvas.width > 0 ? [i] : [],
    );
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
  scroller().scrollTop = lineAt(20).offsetTop;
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
      lines: Array.from({ length: 500 }, (_, line) => ({
        doc: fake(CHANT, 500, 520, 78) as unknown as PDFDocumentProxy,
        number: line + 1,
        w: 520,
        h: 78,
      })),
      start: 0,
      width: null,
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
  const lineTop = (line: number) => lineAt(line).offsetTop;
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

/** The colour and opacity of a line's first pixel, as drawn. */
const firstPixel = () => {
  const canvas = document.querySelector<HTMLCanvasElement>('[role=img] canvas')!;
  return [...canvas.getContext('2d')!.getImageData(0, 0, 1, 1).data];
};
/** The app's text colour as [r, g, b]. */
const textColour = () =>
  getComputedStyle(document.body).color.match(/\d+/g)!.slice(0, 3).map(Number);

test('lines are drawn in the text colour, clear where the paper was', async () => {
  show();
  await toggle();
  await onLines();
  // The fake draws black over the whole line, so it comes out all text colour.
  await vi.waitFor(() => expect(firstPixel()).toEqual([...textColour(), 255]));
  const line = document.querySelector('[role=img]')!;
  expect(getComputedStyle(line).backgroundColor).toBe('rgba(0, 0, 0, 0)');
});

const whiteSwitch = () =>
  [...document.querySelectorAll<HTMLInputElement>('dialog [role=switch]')].find(
    (each) => each.labels?.[0]?.textContent?.trim() === 'White background',
  );

/** The dark theme, as far as the viewer asks: `prefers-color-scheme: dark` matches; other queries as they are. */
let darkSpy: { mockRestore: () => void } | null = null;
function darkScheme(): void {
  const real = window.matchMedia.bind(window);
  darkSpy = vi.spyOn(window, 'matchMedia').mockImplementation((query: string) =>
    query.includes('prefers-color-scheme: dark')
      ? ({
          matches: true,
          media: query,
          addEventListener: () => {},
          removeEventListener: () => {},
        } as unknown as MediaQueryList)
      : real(query),
  );
}

test('White background is for the dark theme: in the light one it is not offered and a stored one is ignored', async () => {
  show(viewerOf(), layoutOf({ white_paper: true }));
  await toggle();
  await onLines();
  expect(whiteSwitch()).toBeUndefined();
  await vi.waitFor(() => expect(firstPixel()).toEqual([...textColour(), 255]));
  expect(getComputedStyle(scroller()).backgroundColor).toBe(
    getComputedStyle(document.body).backgroundColor,
  );
});

test('White background is offered only line by line, and asks the core', async () => {
  darkScheme();
  show();
  await onPage(1);
  expect(whiteSwitch()).toBeUndefined();
  await toggle();
  await onLines();
  expect(whiteSwitch()?.checked).toBe(false);
  whiteSwitch()!.click();
  expect(actions.at(-1)).toEqual({ type: 'SetWhitePaper', on: true });
  expect(document.querySelector('dialog[open]')).toBeNull();
  await toggle();
  await onPage(1);
  expect(whiteSwitch()).toBeUndefined();
});

test('with White background the lines are black on white, beside them too, until it is off', async () => {
  darkScheme();
  const props = show(viewerOf(), layoutOf({ white_paper: true }));
  await toggle();
  await onLines();
  expect(whiteSwitch()?.checked).toBe(true);
  // The fake draws black over the whole line.
  await vi.waitFor(() => expect(firstPixel()).toEqual([0, 0, 0, 255]));
  const background = (element: Element) => getComputedStyle(element).backgroundColor;
  expect(background(scroller())).toBe('rgb(255, 255, 255)');
  props.layout = layoutOf({ white_paper: false });
  await vi.waitFor(() => expect(firstPixel()).toEqual([...textColour(), 255]));
  expect(background(scroller())).toBe(background(document.body));
});

test('at the default size the drawing whose lyrics are body text shows at 65 %, centred', async () => {
  show(viewerOf({ notes: { by_version: [widths('chant')] } }));
  await toggle();
  await onLines();
  // 1000 px less 24 px each side is 151.1 mm; at 65 % that is room for 232 mm: the 180 mm drawing.
  expect(notationFiles()).toEqual(['.notae/notation/bb/chant-180.pdf']);
  // Its 187 mm page at 65 %, not stretched to the window.
  await vi.waitFor(() => expect(lineBox().width).toBeCloseTo((187 * 0.65) / 0.15875, 0));
  const box = scroller().getBoundingClientRect();
  expect(lineBox().left - box.left).toBeCloseTo(
    box.left + scroller().clientWidth - lineBox().right,
    0,
  );
  expect(lineBox().left - box.left).toBeGreaterThan(24);
});

test('Notation size steps the notes a fifth at a time, only line by line, and stops at the ends', async () => {
  const props = show(viewerOf({ notes: { by_version: [widths('chant')] } }));
  await onPage(1);
  expect(stepper('Larger notation')).toBeNull();
  await toggle();
  await onLines();
  await vi.waitFor(() => expect(sizeValue()).toBe('65%'));
  expect(text('dialog .stepper span')).toBe('Notation size');
  document
    .querySelector<HTMLButtonElement>('.bar button[aria-label="Page layout and size"]')!
    .click();
  await vi.waitFor(() => expect(document.querySelector('dialog[open]')).not.toBeNull());
  // Measured at full size, once the menu has grown from its button (#214).
  for (const animation of document.querySelector('dialog[open]')!.getAnimations())
    animation.finish();
  for (const name of ['Smaller notation', 'Larger notation']) {
    const button = stepper(name)!.getBoundingClientRect();
    expect(Math.min(button.width, button.height)).toBeGreaterThanOrEqual(48);
  }
  stepper('Larger notation')!.click();
  expect(actions.at(-1)).toEqual({ type: 'SetNotationSize', percent: 80 });
  stepper('Smaller notation')!.click();
  expect(actions.at(-1)).toEqual({ type: 'SetNotationSize', percent: 55 });
  expect(document.querySelector('dialog[open]')).not.toBeNull();
  props.layout = layoutOf({ notation_size: 25 });
  await vi.waitFor(() => expect(sizeValue()).toBe('25%'));
  expect(stepper('Smaller notation')!.disabled).toBe(true);
  expect(stepper('Larger notation')!.disabled).toBe(false);
  // 170 % does not fit even the narrowest drawing in the room: it is shrunk, so nothing grows further.
  props.layout = layoutOf({ notation_size: 170 });
  await vi.waitFor(() => expect(notationFiles().at(-1)).toBe('.notae/notation/bb/chant-60.pdf'));
  await vi.waitFor(() => expect(stepper('Larger notation')!.disabled).toBe(true));
  // An old drawing, without a width, has no size to step.
  props.viewer = viewerOf();
  await onLines();
  expect(stepper('Larger notation')).toBeNull();
});

test('the drawing that fits the room opens, centred, and another as the window changes', async () => {
  show(viewerOf({ notes: { by_version: [widths('chant')] } }), layoutOf({ notation_size: 100 }));
  await toggle();
  await onLines();
  // 1000 px less the margins is 151.1 mm: the 120 mm drawing, its 127 mm page at print size.
  expect(notationFiles()).toEqual(['.notae/notation/bb/chant-120.pdf']);
  await vi.waitFor(() => expect(lineBox().width).toBeCloseTo(127 / 0.15875, 0));
  // Down at line 20 of 40, then a window with room for 180 mm.
  await vi.waitFor(() => expect(scroller().scrollHeight).toBeGreaterThan(3000));
  scroller().scrollTop = lineAt(20).offsetTop;
  await settled();
  lineCount = 20;
  await page.viewport(1300, 800);
  await vi.waitFor(() =>
    expect(notationFiles()).toEqual([
      '.notae/notation/bb/chant-120.pdf',
      '.notae/notation/bb/chant-180.pdf',
    ]),
  );
  await vi.waitFor(() => expect(labels()).toContain('Line 2 of 20'));
  // The same part of the piece: halfway.
  await vi.waitFor(() => expect(scroller().scrollTop).toBeCloseTo(lineAt(10).offsetTop, -1));
  expect(opened.map((doc) => doc.closed)).toEqual([false, true, false]);
  // Narrower than any: the narrowest.
  await page.viewport(300, 800);
  await vi.waitFor(() => expect(notationFiles().at(-1)).toBe('.notae/notation/bb/chant-60.pdf'));
});

test('with Native notation on, a score with drawings opens line by line, the switch turns it off', async () => {
  const native = layoutOf({ native_notation: true });
  const props = show(viewerOf(), native);
  await onLines();
  expect(lineSwitch()?.checked).toBe(true);
  await toggle();
  await onPage(1);
  // The next score opens line by line again.
  const other = { ...row, note_key: 'other', relative_path: 'other.pdf' };
  props.viewer = viewerOf({ row: other });
  await onLines();
  // One without drawings shows its PDF, and no switch.
  props.viewer = viewerOf({ row, notes: { by_version: [] } });
  await onPage(1);
  expect(lineSwitch()).toBeNull();
  expect(text('.cue')).toBe('');
});

/** A set's piece with hand drawings on its first page. */
const drawnPiece = (more: Partial<ViewerState> = {}) =>
  viewerOf({
    set_id: 's',
    row: { ...row, item_id: 'i1' },
    overlay: {
      content_key: row.note_key,
      pages: [{ page: 0, strokes: [], texts: [{ x: 0.5, y: 0.5, text: 'p', size: 0.02 }] }],
    },
    ...more,
  });

test('a piece with hand drawings opens as the PDF, and says so', async () => {
  show(drawnPiece(), layoutOf({ native_notation: true }));
  await vi.waitFor(() =>
    expect(text('.cue')).toBe('This score has hand drawings, so it opens as the PDF'),
  );
  await onPage(1);
  await settled();
  expect(notationFiles()).toEqual([]);
  expect(lineSwitch()?.checked).toBe(false);
  // Without the setting it says nothing.
  void unmount(shown!);
  document.body.replaceChildren();
  show(drawnPiece());
  await onPage(1);
  await settled();
  expect(text('.cue')).toBe('');
});

/** Draws on [layer] from ([x], [y]) to the right, in parts of its size. */
async function stroke(layer: Element, x: number, y: number): Promise<void> {
  const box = layer.getBoundingClientRect();
  const at = (type: string, dx: number) =>
    layer.dispatchEvent(
      new PointerEvent(type, {
        bubbles: true,
        cancelable: true,
        pointerId: 1,
        pointerType: 'mouse',
        buttons: type === 'pointerup' ? 0 : 1,
        clientX: box.left + (x + dx) * box.width,
        clientY: box.top + y * box.height,
      }),
    );
  at('pointerdown', 0);
  at('pointermove', 0.2);
  at('pointerup', 0.2);
  await tick();
}

test('Draw in the line view draws on the lines, kept with their line', async () => {
  show(drawnPiece({ overlay: null }), layoutOf({ native_notation: true }));
  await onLines();
  const button = (name: string) =>
    document.querySelector<HTMLButtonElement>(`button[aria-label="${name}"]`);
  button('Draw')!.click();
  await tick();
  expect(labels()).toContain('Line 2 of 40');
  expect(text('.cue')).toBe('');
  await stroke(lineAt(2).querySelector('.layer')!, 0.3, 0.5);
  const saved = actions.findLast((action) => action.type === 'SaveScoreOverlay');
  if (saved?.type !== 'SaveScoreOverlay') throw new Error('not saved');
  expect(saved.overlay.pages.map(({ page }) => page)).toEqual([200_000_002]);
  button('Draw')!.click();
  await tick();
  // Saved, it shows on its line, and Hide drawings hides it.
  expect(lineAt(2).querySelectorAll('.layer polyline')).toHaveLength(1);
  expect(lineAt(1).querySelectorAll('.layer polyline')).toHaveLength(0);
  button('Hide drawings')!.click();
  await tick();
  expect(document.querySelector('.layer')).toBeNull();
});

test('a piece with marks on its lines opens line by line', async () => {
  const overlay = {
    content_key: row.note_key,
    pages: [{ page: 200_000_001, strokes: [], texts: [{ x: 0.5, y: 0.5, text: 'p', size: 0.3 }] }],
  };
  show(drawnPiece({ overlay }), layoutOf({ native_notation: true }));
  await onLines();
  expect(lineAt(1).querySelector('.layer text')?.textContent?.trim()).toBe('p');
});

test('Draw while the lines open shows the PDF to draw on, and says so', async () => {
  const opening = Promise.withResolvers<void>();
  hold = (path) => (path.startsWith('.notae/') ? opening.promise : undefined);
  show(drawnPiece({ overlay: null }), layoutOf({ native_notation: true }));
  // Drawing starts on the PDF while the lines are still opening.
  await onPage(1);
  const draw = document.querySelector<HTMLButtonElement>('button[aria-label="Draw"]')!;
  expect(draw.disabled).toBe(false);
  draw.click();
  await onPage(1);
  expect(text('.cue')).toBe('Drawing is on the PDF, so it is shown');
  // #137: a raised card in the app's colours, which reads on the white page.
  const cue = getComputedStyle(document.querySelector('.cue')!);
  const probe = document.body.appendChild(document.createElement('div'));
  probe.style.background = 'var(--surface)';
  probe.style.color = 'var(--text)';
  expect(cue.backgroundColor).toBe(getComputedStyle(probe).backgroundColor);
  expect(cue.color).toBe(getComputedStyle(probe).color);
  expect(cue.boxShadow).not.toBe('none');
  probe.remove();
  expect(draw.getAttribute('aria-pressed')).toBe('true');
  expect(lineSwitch()?.checked).toBe(false);
});

/** The page thumbnails beside the pages (W2): each button's name, `*` after those on screen. */
const strip = () =>
  [...document.querySelectorAll<HTMLButtonElement>('nav.strip button')].map(
    (button) =>
      `${button.getAttribute('aria-label')}${button.getAttribute('aria-current') === 'page' ? '*' : ''}`,
  );
const PDF_ONLY = { notes: null };

test('thumbnail_strip_lists_pages_and_jumps', async () => {
  show(viewerOf(PDF_ONLY));
  await onPage(1);
  await vi.waitFor(() => expect(strip()).toHaveLength(6));
  // Their own names: what they do, not the page pictures' (#166 review).
  expect(strip()).toEqual([1, 2, 3, 4, 5, 6].map((n) => `Go to page ${n}${n === 1 ? '*' : ''}`));
  // The thumbnails are pictures of the pages, drawn small.
  await vi.waitFor(() =>
    expect(document.querySelector<HTMLCanvasElement>('nav.strip canvas')!.width).toBeGreaterThan(0),
  );
  document.querySelectorAll<HTMLButtonElement>('nav.strip button')[3]!.click();
  await onPage(4);
  expect(bar()).toBe('4 / 6');
  // Not on a narrow window: the pages have the width.
  await page.viewport(600, 800);
  await vi.waitFor(() => expect(strip()).toEqual([]));
});

test('current_page_marked_in_strip', async () => {
  show(viewerOf(PDF_ONLY));
  await onPage(1);
  key('ArrowRight');
  await onPage(2);
  await vi.waitFor(() => expect(strip()[1]).toBe('Go to page 2*'));
  expect(strip().filter((name) => name.endsWith('*'))).toHaveLength(1);
});

test('two_pages_shows_pairs', async () => {
  const props = show(viewerOf(PDF_ONLY), layoutOf({ viewer_pages: 'Two' }));
  await vi.waitFor(() => expect(labels()).toEqual(['Page 1 of 6', 'Page 2 of 6']));
  await vi.waitFor(() =>
    expect(strip().slice(0, 3)).toEqual(['Go to page 1*', 'Go to page 2*', 'Go to page 3']),
  );
  key('ArrowRight');
  await vi.waitFor(() => expect(labels()).toEqual(['Page 3 of 6', 'Page 4 of 6']));
  // The bar's Two pages button is on, and turns it off.
  const two = [...document.querySelectorAll<HTMLButtonElement>('.bar button')].find(
    (button) => button.textContent?.trim() === 'Two pages',
  )!;
  expect(two.getAttribute('aria-pressed')).toBe('true');
  two.click();
  expect(actions.at(-1)).toEqual({
    type: 'SetViewerLook',
    layout: 'Pages',
    pages: 'One',
    scale: props.layout.viewer_scale,
  });
});

test('each score opens at Fit: a zoom stays with the score it was made on', async () => {
  // Zoomed on the last score: this one opens at Fit, and the core is told.
  const props = show(viewerOf(), layoutOf({ viewer_scale: { type: 'Percent', value: 75 } }));
  await onPage(1);
  const fit = document.querySelector<HTMLButtonElement>('.bar .zoom .fit')!;
  expect(fit.textContent?.trim()).toBe('Fit');
  expect(actions).toContainEqual({
    type: 'SetViewerLook',
    layout: 'Pages',
    pages: 'One',
    scale: { type: 'FitPage' },
  });
  document.querySelector<HTMLButtonElement>('.bar button[aria-label="Zoom in"]')!.click();
  props.layout = layoutOf({ viewer_scale: { type: 'Percent', value: 75 } });
  flushSync();
  expect(fit.textContent?.trim()).toBe('75%');
  // The next piece of a set opens at Fit again.
  actions = [];
  props.viewer = viewerOf({ row: (golden as Snapshot).rows[1]! });
  await vi.waitFor(() =>
    expect(document.querySelector('.bar .zoom .fit')?.textContent?.trim()).toBe('Fit'),
  );
  expect(actions.at(-1)).toMatchObject({ type: 'SetViewerLook', scale: { type: 'FitPage' } });
});

test('the bar zooms in and out and back to Fit, and Line by line turns the lines on', async () => {
  show(viewerOf(), layoutOf({ viewer_scale: { type: 'FitPage' } }));
  await onPage(1);
  const named = (name: string) =>
    document.querySelector<HTMLButtonElement>(`.bar button[aria-label="${name}"]`)!;
  const fit = document.querySelector<HTMLButtonElement>('.bar .zoom .fit')!;
  expect(fit.textContent?.trim()).toBe('Fit');
  // An A4 page fitted in 744 px of height is at about 66 %: zoom goes on from there, either way.
  named('Zoom in').click();
  expect(actions.at(-1)).toMatchObject({ scale: { type: 'Percent', value: 75 } });
  named('Zoom in').click();
  expect(actions.at(-1)).toMatchObject({ scale: { type: 'Percent', value: 100 } });
  named('Zoom out').click();
  expect(actions.at(-1)).toMatchObject({ scale: { type: 'Percent', value: 75 } });
  fit.click();
  expect(actions.at(-1)).toMatchObject({ scale: { type: 'FitPage' } });
  named('Zoom out').click();
  expect(actions.at(-1)).toMatchObject({ scale: { type: 'Percent', value: 50 } });
  fit.click();
  expect(actions.at(-1)).toMatchObject({ scale: { type: 'FitPage' } });
  const lines = [...document.querySelectorAll<HTMLButtonElement>('.bar button')].find(
    (button) => button.textContent?.trim() === 'Line by line',
  )!;
  expect(lines.getAttribute('aria-pressed')).toBe('false');
  lines.click();
  await onLines();
  expect(lines.getAttribute('aria-pressed')).toBe('true');
  // No thumbnails of pages beside lines.
  expect(strip()).toEqual([]);
});

/** The animations running in the pages' area, with the properties each moves. */
const turning = () =>
  document
    .querySelector('.area')!
    .getAnimations({ subtree: true })
    .map((animation) =>
      (animation.effect as KeyframeEffect)
        .getKeyframes()
        .flatMap((frame) =>
          Object.keys(frame).filter(
            (name) => !['offset', 'computedOffset', 'easing', 'composite'].includes(name),
          ),
        ),
    );

test('page_turn_moves_with_transform', async () => {
  show(viewerOf(PDF_ONLY));
  await onPage(1);
  // Opening is the screen change's: the page does not slide in by itself.
  expect(turning()).toEqual([]);
  key('ArrowRight');
  await onPage(2);
  const moving = turning();
  expect(moving).toHaveLength(1);
  // Only transform and opacity: nothing is laid out again during the turn.
  expect(new Set(moving[0])).toEqual(new Set(['transform', 'opacity']));
});

test('reduced_motion_turns_without_slide', async () => {
  const media = vi.spyOn(window, 'matchMedia').mockImplementation(
    (query: string) =>
      ({
        matches: query.includes('reduce'),
        media: query,
        addEventListener: () => {},
        removeEventListener: () => {},
      }) as unknown as MediaQueryList,
  );
  try {
    show(viewerOf(PDF_ONLY));
    await onPage(1);
    key('ArrowRight');
    await onPage(2);
    expect(turning()).toEqual([]);
  } finally {
    media.mockRestore();
  }
});

/** A screen change running, as motion.ts screenChange marks it on the page's root for its whole time. */
function screenChanging(): () => void {
  document.documentElement.dataset.screenChange = 'over';
  return () => delete document.documentElement.dataset.screenChange;
}
/** A click as the browser gives it during a view transition: to the page's root, at [x] and [y]. */
const rootClick = (x: number, y: number, detail = 1) =>
  document.documentElement.dispatchEvent(
    new MouseEvent('click', { clientX: x, clientY: y, detail, bubbles: true }),
  );
const middleOf = () => {
  const area = document.querySelector('.area')!.getBoundingClientRect();
  return { area, y: area.top + area.height / 2 };
};

test('#168: a tap while the screen changes still turns the page', async () => {
  const done = screenChanging();
  try {
    show(viewerOf(PDF_ONLY));
    await onPage(1);
    const { area, y } = middleOf();
    rootClick(area.right - 10, y);
    await onPage(2);
    // Within the 24 px the new screen slides by, a tap just off its edge counts at the edge.
    rootClick(area.left - 13, y);
    await onPage(1);
    // Not one on the bar above the pages.
    rootClick(area.right - 10, area.top - 10);
    await settled();
    await onPage(1);
  } finally {
    done();
  }
});

test('with the setting off a tap on the side turns nothing', async () => {
  const props = show(viewerOf(PDF_ONLY), layoutOf({ edge_taps: false }));
  await onPage(1);
  const { area, y } = middleOf();
  const tap = () =>
    document
      .elementFromPoint(area.right - 10, y)!
      .dispatchEvent(
        new MouseEvent('click', { clientX: area.right - 10, clientY: y, detail: 1, bubbles: true }),
      );
  tap();
  await settled();
  await onPage(1);
  props.layout = layoutOf();
  await settled();
  tap();
  await onPage(2);
});

test('#168: a root tap with no screen change, or a second click of a double, does nothing', async () => {
  show(viewerOf(PDF_ONLY));
  await onPage(1);
  const { area, y } = middleOf();
  rootClick(area.right - 10, y);
  await settled();
  await onPage(1);
  const done = screenChanging();
  try {
    rootClick(area.right - 10, y, 2);
    await settled();
    await onPage(1);
  } finally {
    done();
  }
});

test('#168: a root tap while the viewer is closing (a change back) does not turn the page', async () => {
  show(viewerOf(PDF_ONLY));
  await onPage(1);
  const { area, y } = middleOf();
  document.documentElement.dataset.screenChange = 'away';
  try {
    rootClick(area.right - 10, y);
    await settled();
    await onPage(1);
  } finally {
    delete document.documentElement.dataset.screenChange;
  }
});

test('#168: a root tap before the PDF has opened sends nothing, even in a set', async () => {
  let open = () => {};
  hold = () => new Promise<void>((resolve) => (open = resolve));
  const done = screenChanging();
  try {
    show(viewerOf({ ...PDF_ONLY, set_id: 's', has_next: true, has_previous: true }));
    await settled();
    const { area, y } = middleOf();
    rootClick(area.left + 10, y);
    rootClick(area.right - 10, y);
    // A tap right on the area before the PDF is in sends nothing either.
    (document.querySelector('.area') as HTMLElement).click();
    await settled();
    expect(actions).toEqual([]);
    open();
    await onPage(1);
  } finally {
    done();
  }
});

test('#168: a root tap on the thumbnails, beyond the slide, is not a page tap', async () => {
  const done = screenChanging();
  try {
    show(viewerOf({ ...PDF_ONLY, set_id: 's', has_previous: true }));
    await onPage(1);
    await vi.waitFor(() => expect(strip()).toHaveLength(6));
    const { area, y } = middleOf();
    const thumbs = document.querySelector('nav.strip')!.getBoundingClientRect();
    expect(thumbs.right).toBeLessThanOrEqual(area.left + 1);
    rootClick(thumbs.left + thumbs.width / 2, y);
    await settled();
    expect(actions).toEqual([]);
  } finally {
    done();
  }
});

test('the thumbnails wait for the first page, then draw a few at a time', async () => {
  const held: (() => void)[] = [];
  // The page's renders (its preview, then the sharp page) wait until let go; then they all go.
  let pagesGo = false;
  const pages: (() => void)[] = [];
  const first = () => {
    pagesGo = true;
    pages.splice(0).forEach((go) => go());
  };
  renderHold = (width) =>
    // The thumbnails are 84 CSS pixels wide; the page far wider.
    width < 200
      ? new Promise<void>((resolve) => held.push(resolve))
      : pagesGo
        ? undefined
        : new Promise<void>((resolve) => pages.push(resolve));
  show(viewerOf(PDF_ONLY));
  await onPage(1);
  await settled();
  expect(strip()).toEqual([]);
  first();
  await vi.waitFor(() => expect(strip()).toHaveLength(6));
  await vi.waitFor(() => expect(held.length).toBeGreaterThan(0));
  await settled();
  expect(rendering).toBeLessThanOrEqual(2);
  // As each is done, the next starts.
  while (held.length > 0) {
    held.shift()!();
    await settled();
    expect(rendering).toBeLessThanOrEqual(2);
  }
  await vi.waitFor(() =>
    expect(
      [...document.querySelectorAll<HTMLCanvasElement>('nav.strip canvas:not(.cover)')].every(
        (canvas) => canvas.width > 0,
      ),
    ).toBe(true),
  );
});
