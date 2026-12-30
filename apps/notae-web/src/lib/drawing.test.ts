import { expect, test } from 'vitest';
import type { Overlay } from './core/types';
import { cssColor, DrawSession, drawTarget, routeTouch, saveAction, touches } from './drawing';

test('where a pointer goes, as on Android', () => {
  expect(routeTouch('pen', false, 1, false)).toBe('move_page');
  expect(routeTouch('pen', false, 1, true)).toBe('draw');
  expect(routeTouch('eraser', true, 1, true)).toBe('erase');
  expect(routeTouch('touch', false, 1, true)).toBe('draw');
  expect(routeTouch('touch', false, 2, true)).toBe('move_page');
  expect(routeTouch('touch', true, 1, true)).toBe('move_page');
  expect(routeTouch('mouse', true, 1, true)).toBe('draw');
});

test('a pen line goes into the page it was drawn on, and undo and redo walk the history', () => {
  const session = new DrawSession(null, 'key');
  session.begin(2, 0.1, 0.1);
  session.extend(0.2, 0.2);
  expect(session.overlay().pages).toEqual([]);
  expect(session.active?.stroke.points).toEqual([0.1, 0.1, 0.2, 0.2]);
  session.end();
  expect(session.changed).toBe(true);
  expect(session.overlay()).toEqual({
    content_key: 'key',
    pages: [
      {
        page: 2,
        strokes: [{ tool: 'pen', color: 0xff000000, width: 0.003, points: [0.1, 0.1, 0.2, 0.2] }],
        texts: [],
      },
    ],
  });
  session.undo();
  expect(session.overlay().pages).toEqual([]);
  expect(session.changed).toBe(false);
  session.redo();
  expect(session.overlay().pages).toHaveLength(1);
});

test('the highlighter and the pen draw in their own colours', () => {
  const session = new DrawSession(null, 'key');
  session.tool = 'highlighter';
  session.begin(0, 0.5, 0.5);
  session.end();
  session.tool = 'pen';
  session.penColor = 0xffd32f2f;
  session.begin(0, 0.5, 0.5);
  session.end();
  const [highlight, red] = session.overlay().pages[0]!.strokes;
  expect(highlight).toMatchObject({ tool: 'highlighter', color: 0x66ffeb3b, width: 0.02 });
  expect(red).toMatchObject({ tool: 'pen', color: 0xffd32f2f, width: 0.003 });
});

test('the eraser takes the lines it touches; an emptied page goes', () => {
  const initial: Overlay = {
    content_key: 'old',
    pages: [
      {
        page: 0,
        strokes: [{ tool: 'pen', color: 0xff000000, width: 0.003, points: [0, 0, 1, 0] }],
        texts: [],
      },
    ],
  };
  const session = new DrawSession(initial, 'new');
  expect(session.overlay().content_key).toBe('new');
  // The pen's eraser end erases whatever the tool, and the tool comes back.
  session.begin(0, 0.5, 0.005, true);
  session.end();
  expect(session.tool).toBe('pen');
  expect(session.overlay().pages).toEqual([]);
  expect(touches({ tool: 'pen', color: 0, width: 0, points: [0.3, 0.3] }, 0.305, 0.3)).toBe(true);
});

test('text is added and deleted, and a page is cleared', () => {
  const session = new DrawSession(null, 'key');
  session.addText(1, 0.2, 0.3, '  ');
  expect(session.changed).toBe(false);
  session.addText(1, 0.2, 0.3, 'breathe');
  session.addText(1, 0.4, 0.3, 'forte');
  session.deleteText(1, 0);
  expect(session.overlay().pages[0]!.texts).toEqual([
    { x: 0.4, y: 0.3, text: 'forte', size: 0.025 },
  ]);
  session.clearPage(1);
  expect(session.overlay().pages).toEqual([]);
});

test('ARGB colours as CSS', () => {
  expect(cssColor(0xff000000)).toBe('rgb(0 0 0 / 1)');
  expect(cssColor(0x66ffeb3b)).toBe('rgb(255 235 59 / 0.4)');
});

test('marks go to the score, and to a set item only with In this set only', () => {
  const row = { note_key: 'k', item_id: 'i1' };
  expect(drawTarget({ set_id: null, row: { note_key: 'k', item_id: null } }, false)).toEqual({
    note_key: 'k',
  });
  expect(drawTarget({ set_id: 's1', row }, false)).toEqual({ note_key: 'k' });
  expect(drawTarget({ set_id: 's1', row }, true)).toEqual({ set_id: 's1', item_id: 'i1' });
  // A text note in a set has no item to keep marks: set-only needs both.
  expect(drawTarget({ set_id: null, row }, true)).toEqual({ note_key: 'k' });
});

test('a save is SaveScoreOverlay on the score and SaveOverlay on a set item', () => {
  const overlay: Overlay = { content_key: 'k', pages: [] };
  expect(saveAction({ note_key: 'k' }, overlay)).toEqual({
    type: 'SaveScoreOverlay',
    note_key: 'k',
    overlay,
  });
  expect(saveAction({ set_id: 's1', item_id: 'i1' }, overlay)).toEqual({
    type: 'SaveOverlay',
    set_id: 's1',
    item_id: 'i1',
    overlay,
  });
});

test('on lines the eraser reaches a mark from the line under it', () => {
  const draw = new DrawSession(null, 'k');
  draw.lines = [10, 11, 12].map((mark) => ({ mark, aspect: 0.1 }));
  draw.begin(10, 0.5, 0.5);
  draw.extend(0.5, 1.5);
  draw.end();
  draw.tool = 'eraser';
  draw.begin(11, 0.8, 0.3);
  draw.end();
  expect(draw.overlay().pages).toHaveLength(1);
  draw.begin(11, 0.5, 0.3);
  draw.end();
  expect(draw.overlay().pages).toHaveLength(0);
});

test('clearing the lines keeps the marks on the pages', () => {
  const draw = new DrawSession(null, 'k');
  draw.lines = [{ mark: 10, aspect: 0.1 }];
  draw.addText(0, 0.1, 0.1, 'page');
  draw.addText(10, 0.1, 0.1, 'line');
  // As large on the line as on an A4 page of its width.
  expect(draw.overlay().pages[1]?.texts[0]?.size).toBeCloseTo(0.3535);
  draw.clearLines(draw.lines);
  expect(draw.overlay().pages.map(({ page }) => page)).toEqual([0]);
});
