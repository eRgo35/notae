// Pointer input on the drawing layer: who draws and who moves the page, as Drawing.kt routeTouch.
import { flushSync, mount, unmount } from 'svelte';
import { afterEach, expect, test, vi } from 'vitest';
import DrawLayer from './DrawLayer.svelte';

let shown: ReturnType<typeof mount> | null = null;

/** A drawing layer on a 400×600 page in a 200×300 scrolling box, scrolled to (50, 50). */
function show(stylusSeen: boolean) {
  const box = document.body.appendChild(document.createElement('div'));
  box.style.cssText = 'width: 200px; height: 300px; overflow: auto';
  const page = box.appendChild(document.createElement('div'));
  page.style.cssText = 'position: relative; width: 400px; height: 600px';
  const calls = { begin: vi.fn(), extend: vi.fn(), end: vi.fn(), cancel: vi.fn() };
  shown = mount(DrawLayer, {
    target: page,
    props: {
      page: 0,
      w: 400,
      h: 600,
      overlay: null,
      active: null,
      drawing: true,
      tool: 'pen',
      stylusSeen,
      onBegin: calls.begin,
      onExtend: calls.extend,
      onEnd: calls.end,
      onCancel: calls.cancel,
      onStylus: () => {},
      onText: () => {},
      onTextTap: () => {},
    },
  });
  flushSync();
  box.scrollTo(50, 50);
  return { box, calls, svg: page.querySelector('svg')! };
}

function pointer(svg: SVGSVGElement, type: string, id: number, kind: string, x: number, y: number) {
  const box = svg.getBoundingClientRect();
  svg.dispatchEvent(
    new PointerEvent(type, {
      pointerId: id,
      pointerType: kind,
      buttons: type === 'pointerup' ? 0 : 1,
      bubbles: true,
      cancelable: true,
      clientX: box.left + x,
      clientY: box.top + y,
    }),
  );
}

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
});

test('the layer keeps the browser from panning, so a pen always draws', () => {
  const { svg } = show(true);
  expect(getComputedStyle(svg).touchAction).toBe('none');
});

test('once a pen was seen a finger moves the page and draws nothing', () => {
  const { box, calls, svg } = show(true);
  pointer(svg, 'pointerdown', 1, 'touch', 150, 150);
  pointer(svg, 'pointermove', 1, 'touch', 130, 110);
  pointer(svg, 'pointerup', 1, 'touch', 130, 110);
  expect(box.scrollLeft).toBe(70);
  expect(box.scrollTop).toBe(90);
  expect(calls.begin).not.toHaveBeenCalled();
});

test('a pen draws while a resting finger is down, and the finger then moves nothing', () => {
  const { box, calls, svg } = show(true);
  pointer(svg, 'pointerdown', 1, 'touch', 150, 150);
  pointer(svg, 'pointerdown', 2, 'pen', 100, 100);
  pointer(svg, 'pointermove', 1, 'touch', 120, 120);
  pointer(svg, 'pointermove', 2, 'pen', 110, 110);
  pointer(svg, 'pointerup', 2, 'pen', 110, 110);
  expect(calls.begin).toHaveBeenCalledOnce();
  expect(calls.end).toHaveBeenCalledOnce();
  expect(box.scrollLeft).toBe(50);
  expect(box.scrollTop).toBe(50);
});

test('before a pen was seen one finger draws, and a second turns it into a page move', () => {
  const { box, calls, svg } = show(false);
  pointer(svg, 'pointerdown', 1, 'touch', 100, 100);
  pointer(svg, 'pointermove', 1, 'touch', 110, 110);
  expect(calls.begin).toHaveBeenCalledOnce();
  pointer(svg, 'pointerdown', 2, 'touch', 200, 200);
  expect(calls.cancel).toHaveBeenCalledOnce();
  pointer(svg, 'pointermove', 2, 'touch', 190, 180);
  expect(box.scrollLeft).toBe(60);
  expect(box.scrollTop).toBe(70);
  expect(calls.extend).toHaveBeenCalledOnce();
});
