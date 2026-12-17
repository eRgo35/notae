import { afterEach, expect, test, vi } from 'vitest';
import '../look.css';
import {
  closeDialog,
  duration,
  glide,
  motion,
  places,
  reducedMotion,
  screenChange,
} from './motion';

afterEach(() => {
  vi.restoreAllMocks();
  // The own property a test put over Document.prototype's.
  Reflect.deleteProperty(document, 'startViewTransition');
  delete document.documentElement.dataset.screenChange;
});

/** Makes `prefers-reduced-motion: reduce` match, or not. */
function prefersReduced(reduce: boolean): void {
  const real = window.matchMedia.bind(window);
  vi.spyOn(window, 'matchMedia').mockImplementation((query: string) =>
    query === '(prefers-reduced-motion: reduce)'
      ? ({ matches: reduce, media: query } as MediaQueryList)
      : real(query),
  );
}

test('tokens_match_android', () => {
  // NotaeMotion (Motion.kt, Tokens.kt) and the screen fades of the W4 motion spec.
  expect(motion).toEqual({
    short: 120,
    quick: 150,
    medium: 220,
    long: 300,
    fadeOut: 90,
    fadeIn: 220,
    shift: 24,
  });
  const style = getComputedStyle(document.documentElement);
  const token = (name: string) => style.getPropertyValue(name).trim();
  expect(token('--motion-short')).toBe('120ms');
  expect(token('--motion-quick')).toBe('150ms');
  expect(token('--motion-medium')).toBe('220ms');
  expect(token('--motion-long')).toBe('300ms');
  expect(token('--motion-fade-out')).toBe('90ms');
  expect(token('--motion-fade-in')).toBe('220ms');
  expect(token('--motion-shift')).toBe('24px');
  expect(token('--ease-standard')).toBe('cubic-bezier(0.4, 0, 0.2, 1)');
  expect(token('--ease-emphasized')).toBe('cubic-bezier(0.22, 0.25, 0, 1)');
});

test('duration_is_zero_when_reduced', () => {
  prefersReduced(true);
  expect(reducedMotion()).toBe(true);
  expect(duration(motion.medium)).toBe(0);
  prefersReduced(false);
  expect(reducedMotion()).toBe(false);
  expect(duration(motion.medium)).toBe(220);
});

test('screen_change_without_view_transitions_still_updates', async () => {
  // A browser without the View Transitions API.
  Object.defineProperty(document, 'startViewTransition', { value: undefined, configurable: true });
  let updated = false;
  await screenChange(() => {
    updated = true;
  }, 'back');
  expect(updated).toBe(true);
  // The CSS fallback: the new screen comes in, told which way it travels.
  expect(document.documentElement.dataset.screenChange).toBe('back');
});

test('a fallback screen change whose update throws still clears its direction', async () => {
  Object.defineProperty(document, 'startViewTransition', { value: undefined, configurable: true });
  await expect(
    screenChange(() => {
      throw new Error('render bug');
    }, 'forward'),
  ).rejects.toThrow('render bug');
  await new Promise((r) => setTimeout(r, motion.fadeIn + 50));
  expect(document.documentElement.dataset.screenChange).toBeUndefined();
});

test('a second fallback screen change soon after the first runs its fade again', async () => {
  Object.defineProperty(document, 'startViewTransition', { value: undefined, configurable: true });
  const root = document.documentElement;
  await screenChange(() => {}, 'back');
  const seen: (string | null)[] = [];
  const changes = new MutationObserver((records) => seen.push(...records.map((r) => r.oldValue)));
  changes.observe(root, { attributeFilter: ['data-screen-change'], attributeOldValue: true });
  await screenChange(() => {}, 'back');
  seen.push(...changes.takeRecords().map((r) => r.oldValue));
  changes.disconnect();
  // Taken off and put on again, so the animation starts over.
  expect(seen).toEqual(['back', null]);
  expect(root.dataset.screenChange).toBe('back');
});

test('screen_change_with_view_transitions_updates_in_the_transition', async () => {
  let updated = false;
  await screenChange(() => {
    updated = true;
  }, 'forward');
  expect(updated).toBe(true);
});

test('glide_moves_what_moved_by_transform_only', () => {
  prefersReduced(false);
  const [moved, still] = [0, 1].map(() => {
    const box = document.body.appendChild(document.createElement('div'));
    box.style.height = '20px';
    return box;
  });
  const before = places([moved!, still!]);
  moved!.style.marginLeft = '100px';
  glide(before);
  const [animation] = moved!.getAnimations();
  const frames = (animation?.effect as KeyframeEffect).getKeyframes();
  expect(frames.map((frame) => frame.transform)).toEqual(['translate(-100px, 0px)', 'none']);
  expect(frames.flatMap((frame) => Object.keys(frame))).not.toContain('left');
  expect(animation?.effect?.getTiming().duration).toBe(220);
  expect(still!.getAnimations()).toHaveLength(0);
  animation?.cancel();
  // With less motion nothing glides.
  prefersReduced(true);
  const again = places([moved!]);
  moved!.style.marginLeft = '0px';
  glide(again);
  expect(moved!.getAnimations()).toHaveLength(0);
  document.body.replaceChildren();
});

test('places_measures_only_the_window', () => {
  const boxes = Array.from({ length: 100 }, () => {
    const box = document.body.appendChild(document.createElement('div'));
    box.style.height = '100px';
    return box;
  });
  window.scrollTo(0, 2050);
  const inWindow = boxes.filter((box) => {
    const { top, bottom } = box.getBoundingClientRect();
    return bottom > 0 && top < window.innerHeight;
  });
  expect(inWindow.length).toBeGreaterThan(0);
  expect(inWindow.length).toBeLessThan(boxes.length);
  expect([...places(boxes).keys()]).toEqual(inWindow);
  window.scrollTo(0, 0);
  document.body.replaceChildren();
});

test('a view transition the browser aborts leaves no promise unhandled', async () => {
  const aborted = () =>
    Promise.reject(new DOMException('Transition was aborted', 'InvalidStateError'));
  Object.defineProperty(document, 'startViewTransition', {
    configurable: true,
    value: (update: () => void) => {
      update();
      return { ready: aborted(), finished: aborted(), updateCallbackDone: Promise.resolve() };
    },
  });
  const unhandled: unknown[] = [];
  const listen = (event: PromiseRejectionEvent) => {
    event.preventDefault();
    unhandled.push(event.reason);
  };
  window.addEventListener('unhandledrejection', listen);
  try {
    const changed = vi.fn();
    await screenChange(changed, 'forward');
    expect(changed).toHaveBeenCalledOnce();
    await new Promise((resolve) => setTimeout(resolve, 50));
    expect(unhandled).toEqual([]);
  } finally {
    window.removeEventListener('unhandledrejection', listen);
  }
});

test('close_dialog: it closes at once, and a copy of it fades and scales down where it stood (#214)', async () => {
  const dialog = document.body.appendChild(document.createElement('dialog'));
  dialog.innerHTML = '<h2 id="title">Delete set?</h2><button>Delete</button>';
  dialog.showModal();
  for (const animation of dialog.getAnimations()) animation.finish();
  const box = dialog.getBoundingClientRect();
  closeDialog(dialog);
  // The dialog itself is closed: what closing it does (its close event, the keyboard back) happens at once.
  expect(dialog.open).toBe(false);
  const copy = document.querySelector<HTMLDialogElement>('dialog.leaving')!;
  expect(copy).not.toBe(dialog);
  expect(copy.matches(':popover-open')).toBe(true);
  expect(copy.inert).toBe(true);
  expect(copy.getAttribute('aria-hidden')).toBe('true');
  expect(copy.querySelector('[id]')).toBeNull();
  expect(copy.querySelector('h2')?.textContent).toBe('Delete set?');
  const at = copy.getBoundingClientRect();
  expect([at.left, at.top, at.width, at.height]).toEqual([
    box.left,
    box.top,
    box.width,
    box.height,
  ]);
  // Its way in played backwards: Medium, emphasized.
  const [out] = copy.getAnimations();
  const timing = out!.effect!.getComputedTiming();
  expect(timing.duration).toBe(motion.medium);
  expect(timing.direction).toBe('reverse');
  for (const animation of copy.getAnimations({ subtree: true })) animation.finish();
  await vi.waitFor(() => expect(copy.isConnected).toBe(false));
  dialog.remove();
});

test('close_dialog: a closed dialog stays as it is', () => {
  const dialog = document.body.appendChild(document.createElement('dialog'));
  closeDialog(dialog);
  expect(document.querySelector('dialog.leaving')).toBeNull();
  dialog.remove();
});
