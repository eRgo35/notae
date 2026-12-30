// Drawing on a score, as Drawing.kt: the tools, where a pointer goes, where the marks go, and one
// drawing session with undo and redo over every change. Coordinates and widths are fractions of the page (0–1), so
// they survive zoom and another window size, and an overlay drawn on Android shows the same here.
import type { Action, Overlay, PageOverlay, Stroke, Viewer } from './core/types';
import type { StringKey } from './strings.gen';

export type DrawTool = 'pen' | 'highlighter' | 'eraser' | 'text';

export type TouchRoute = 'draw' | 'erase' | 'move_page';

const PEN_WIDTH = 0.003;
const HIGHLIGHTER_WIDTH = 0.02;
const ERASER_RADIUS = 0.01;
export const TEXT_SIZE = 0.025;
/** The height of an A4 page over its width. */
const A4_ASPECT = 1.414;
/** How many lines up or down the eraser looks for the marks that reach it. */
const REACH = 6;
export const BLACK = 0xff000000;
const YELLOW = 0x66ffeb3b;
/** A highlighter colour's opacity (0x66): the notes show through it. */
const TRANSLUCENT = 0x66000000;
const OPAQUE = 0xff000000;

/** The pen's six colours, by name (DrawToolBar.kt). */
export const PEN_COLORS: [number, StringKey][] = [
  [0x000000, 'draw_color_black'],
  [0xd32f2f, 'draw_color_red'],
  [0x1e5fd8, 'draw_color_blue'],
  [0x2e8b45, 'draw_color_green'],
  [0xef7d00, 'draw_color_orange'],
  [0x7b3fc4, 'draw_color_purple'],
];

/** The highlighter's six colours, by name. */
export const HIGHLIGHTER_COLORS: [number, StringKey][] = [
  [0xffeb3b, 'draw_color_yellow'],
  [0x8be28f, 'draw_color_green'],
  [0x8ccbff, 'draw_color_blue'],
  [0xff9ec7, 'draw_color_pink'],
  [0xffc078, 'draw_color_orange'],
  [0xcdb0ff, 'draw_color_purple'],
];

/** "More colors", for the pen and the highlighter: rows of six. */
// prettier-ignore
export const DRAW_COLORS = [
  0x000000, 0x4a4a4f, 0x8a8a90, 0xc4c4c9, 0x7a4a21, 0xb07a45,
  0x7f1717, 0xd32f2f, 0xf0625d, 0xff9ec7, 0xd81b7a, 0x8e1457,
  0xa84300, 0xef7d00, 0xffb04d, 0xffd400, 0xa08a00, 0x5c5200,
  0x14532d, 0x2e8b45, 0x63c26f, 0x00897b, 0x4db6ac, 0x0b4f4a,
  0x0d2f7a, 0x1e5fd8, 0x6aa5ff, 0x0288b8, 0x7b3fc4, 0xb48cf0,
];

/** An ARGB colour without its opacity. */
export const rgbOf = (color: number): number => color % 0x1000000;

/** [rgb] as the ARGB colour a pen draws in, translucent for the [highlighter]. */
export const penColor = (rgb: number, highlighter: boolean): number =>
  rgb + (highlighter ? TRANSLUCENT : OPAQUE);

/** [rgb]'s name: a string and the number it takes, "Color 5" when it has no name of its own. */
export function colorName(rgb: number): [StringKey, number] {
  const named = [...PEN_COLORS, ...HIGHLIGHTER_COLORS].find(([color]) => color === rgb);
  return [named?.[1] ?? 'draw_color_number', DRAW_COLORS.indexOf(rgb) + 1];
}

/**
 * Drawing.kt `routeTouch`: outside drawing mode a pointer moves the page; in it a pen draws and its eraser end erases.
 * A finger moves the page once a pen has been seen (so a resting palm never draws); before that one finger draws and
 * two move the page. A mouse draws.
 */
export function routeTouch(
  type: 'pen' | 'eraser' | 'touch' | 'mouse',
  stylusSeen: boolean,
  pointers: number,
  drawing: boolean,
): TouchRoute {
  if (!drawing) return 'move_page';
  if (type === 'eraser') return 'erase';
  if (type === 'pen' || type === 'mouse') return 'draw';
  return stylusSeen || pointers > 1 ? 'move_page' : 'draw';
}

/** Where marks go: the score, which shows them wherever it opens, or a set item's own ("In this set only"). */
export type DrawTarget = { note_key: string } | { set_id: string; item_id: string };

/** Where marks drawn in [viewer] go: the set item's own when [setOnly] and it is one, else the score's. */
export function drawTarget(
  viewer: Pick<Viewer, 'set_id'> & { row: Pick<Viewer['row'], 'note_key' | 'item_id'> },
  setOnly: boolean,
): DrawTarget {
  const { set_id } = viewer;
  const { item_id, note_key } = viewer.row;
  return setOnly && set_id !== null && item_id !== null ? { set_id, item_id } : { note_key };
}

/** The action that saves [overlay] as every mark on [target]. */
export function saveAction(target: DrawTarget, overlay: Overlay): Action {
  return 'note_key' in target
    ? { type: 'SaveScoreOverlay', note_key: target.note_key, overlay }
    : { type: 'SaveOverlay', set_id: target.set_id, item_id: target.item_id, overlay };
}

/** An ARGB colour as CSS. */
export function cssColor(argb: number): string {
  const a = ((argb >>> 24) & 0xff) / 255;
  return `rgb(${(argb >>> 16) & 0xff} ${(argb >>> 8) & 0xff} ${argb & 0xff} / ${Math.round(a * 1000) / 1000})`;
}

/** [overlay] with page [page] changed by [change]; a page left empty is dropped. */
function edit(overlay: Overlay, page: number, change: (old: PageOverlay) => PageOverlay): Overlay {
  const old = overlay.pages.find((p) => p.page === page) ?? { page, strokes: [], texts: [] };
  const next = change(old);
  const others = overlay.pages.filter((p) => p.page !== page);
  const pages =
    next.strokes.length === 0 && next.texts.length === 0
      ? others
      : [...others, next].sort((a, b) => a.page - b.page);
  return { ...overlay, pages };
}

/** The distance from ([x], [y]) to the segment [a]–[b]. */
function distance(ax: number, ay: number, bx: number, by: number, x: number, y: number): number {
  const dx = bx - ax;
  const dy = by - ay;
  const length = dx * dx + dy * dy;
  const t = length === 0 ? 0 : Math.min(1, Math.max(0, ((x - ax) * dx + (y - ay) * dy) / length));
  return Math.hypot(x - (ax + t * dx), y - (ay + t * dy));
}

/** Whether the eraser at ([x], [y]) is within its radius of any segment of [stroke]; [tall] stretches what goes down. */
export function touches(stroke: Stroke, x: number, y: number, tall = 1): boolean {
  const p = tall === 1 ? stroke.points : stroke.points.map((v, i) => (i % 2 === 1 ? v * tall : v));
  y *= tall;
  if (p.length < 2) return false;
  if (p.length < 4) return distance(p[0]!, p[1]!, p[0]!, p[1]!, x, y) <= ERASER_RADIUS;
  for (let i = 0; i + 3 < p.length; i += 2) {
    if (distance(p[i]!, p[i + 1]!, p[i + 2]!, p[i + 3]!, x, y) <= ERASER_RADIUS) return true;
  }
  return false;
}

const same = (a: Overlay, b: Overlay) => JSON.stringify(a) === JSON.stringify(b);

/**
 * One drawing session on a score's or a set item's overlay: the chosen tool, the line being drawn, and undo/redo over every change.
 * Each change makes a new overlay; [overlay] is the current one, which the viewer saves when the session [changed].
 */
export class DrawSession {
  tool: DrawTool = 'pen';
  /** The pens' ARGB colours. */
  penColor = BLACK;
  highlighterColor = YELLOW;
  /** The line being drawn and its page; not yet in the history. */
  active: { page: number; stroke: Stroke } | null = null;
  #history: Overlay[];
  #index = 0;
  #erasing: Overlay | null = null;
  #erasePage = 0;
  /**
   * The lines drawn on, one under another: the page number each one's marks are kept under and its height over its
   * width; empty on the PDF's pages. A line is much wider than high and touches those beside it, so there the eraser and
   * the text's size go by its shape, and the eraser takes marks of the lines near too.
   */
  lines: { mark: number; aspect: number }[] = [];
  /** The tool to go back to after the pen's eraser end. */
  #toolBeforeErase: DrawTool | null = null;

  constructor(initial: Overlay | null, contentKey: string) {
    this.#history = [{ content_key: contentKey, pages: initial?.pages ?? [] }];
  }

  get canUndo(): boolean {
    return this.#index > 0;
  }

  get canRedo(): boolean {
    return this.#index < this.#history.length - 1;
  }

  /** Whether the drawings differ from what the session started with. */
  get changed(): boolean {
    return this.#index > 0;
  }

  /** The current drawings, the line being drawn not included. */
  overlay(): Overlay {
    return this.#erasing ?? this.#current();
  }

  /** The drawings as of the last finished change: [overlay] without an erasing still going on. A new object each change. */
  committed(): Overlay {
    return this.#current();
  }

  /** Starts a line, or erasing, at page fractions ([x], [y]); [erase] for a pen's eraser end. */
  begin(page: number, x: number, y: number, erase = false): void {
    if (erase && this.tool !== 'eraser') {
      this.#toolBeforeErase = this.tool;
      this.tool = 'eraser';
    }
    switch (this.tool) {
      case 'eraser':
        this.#erasing = this.#current();
        this.#erasePage = page;
        this.#erase(x, y);
        break;
      case 'text':
        break;
      default:
        this.active = {
          page,
          stroke: {
            tool: this.tool === 'highlighter' ? 'highlighter' : 'pen',
            color: this.tool === 'highlighter' ? this.highlighterColor : this.penColor,
            width: this.tool === 'highlighter' ? HIGHLIGHTER_WIDTH : PEN_WIDTH,
            points: [x, y],
          },
        };
    }
  }

  extend(x: number, y: number): void {
    if (this.#erasing !== null) {
      this.#erase(x, y);
      return;
    }
    if (this.active === null) return;
    const { page, stroke } = this.active;
    this.active = { page, stroke: { ...stroke, points: [...stroke.points, x, y] } };
  }

  end(): void {
    const erased = this.#erasing;
    if (erased !== null) {
      this.#erasing = null;
      this.#commit(erased);
    }
    const active = this.active;
    if (active !== null) {
      this.active = null;
      this.#commit(
        edit(this.#current(), active.page, (p) => ({
          ...p,
          strokes: [...p.strokes, active.stroke],
        })),
      );
    }
    if (this.#toolBeforeErase !== null) {
      this.tool = this.#toolBeforeErase;
      this.#toolBeforeErase = null;
    }
  }

  /** Drops the line or erasing in progress. */
  cancel(): void {
    this.active = null;
    this.#erasing = null;
    if (this.#toolBeforeErase !== null) {
      this.tool = this.#toolBeforeErase;
      this.#toolBeforeErase = null;
    }
  }

  addText(page: number, x: number, y: number, text: string): void {
    if (text.trim() === '') return;
    this.#commit(
      edit(this.#current(), page, (p) => ({
        ...p,
        texts: [...p.texts, { x, y, text, size: this.#textSize(page) }],
      })),
    );
  }

  deleteText(page: number, index: number): void {
    this.#commit(
      edit(this.#current(), page, (p) => ({ ...p, texts: p.texts.filter((_, i) => i !== index) })),
    );
  }

  clearPage(page: number): void {
    this.#commit(edit(this.#current(), page, (p) => ({ ...p, strokes: [], texts: [] })));
  }

  /** Drops the marks on [lines]. */
  clearLines(lines: { mark: number }[]): void {
    const marks = new Set(lines.map(({ mark }) => mark));
    const now = this.#current();
    this.#commit({ ...now, pages: now.pages.filter(({ page }) => !marks.has(page)) });
  }

  /** A new text's size, a part of the height of [page]: on a line, what it is on an A4 page as wide. */
  #textSize(page: number): number {
    const line = this.lines.find(({ mark }) => mark === page);
    return line === undefined ? TEXT_SIZE : (TEXT_SIZE * A4_ASPECT) / line.aspect;
  }

  undo(): void {
    if (this.canUndo) this.#index--;
  }

  redo(): void {
    if (this.canRedo) this.#index++;
  }

  #current(): Overlay {
    return this.#history[this.#index]!;
  }

  #commit(next: Overlay): void {
    if (same(next, this.#current())) return;
    this.#history.length = this.#index + 1;
    this.#history.push(next);
    this.#index = this.#history.length - 1;
  }

  #erase(x: number, y: number): void {
    const current = this.#erasing;
    if (current === null) return;
    const without = (from: Overlay, page: number, at: number, tall: number) =>
      edit(from, page, (p) => ({
        ...p,
        strokes: p.strokes.filter((stroke) => !touches(stroke, x, at, tall)),
      }));
    const here = this.lines.findIndex(({ mark }) => mark === this.#erasePage);
    if (here < 0) {
      this.#erasing = without(current, this.#erasePage, y, 1);
      return;
    }
    const first = Math.max(0, here - REACH);
    // Down from the first line's top, in line widths.
    let down = y * this.lines[here]!.aspect;
    for (const { aspect } of this.lines.slice(first, here)) down += aspect;
    let next = current;
    for (const { mark, aspect } of this.lines.slice(first, here + REACH + 1)) {
      next = without(next, mark, down / aspect, aspect);
      down -= aspect;
    }
    this.#erasing = next;
  }
}
