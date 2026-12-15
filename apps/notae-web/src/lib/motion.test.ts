import { afterEach, expect, test, vi } from 'vitest';
import '../look.css';
import { duration, motion, reducedMotion, screenChange } from './motion';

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
    medium: 220,
    long: 300,
    fadeOut: 90,
    fadeIn: 220,
    shift: 24,
  });
  const style = getComputedStyle(document.documentElement);
  const token = (name: string) => style.getPropertyValue(name).trim();
  expect(token('--motion-short')).toBe('120ms');
  expect(token('--motion-medium')).toBe('220ms');
  expect(token('--motion-long')).toBe('300ms');
  expect(token('--motion-fade-out')).toBe('90ms');
  expect(token('--motion-fade-in')).toBe('220ms');
  expect(token('--motion-shift')).toBe('24px');
  expect(token('--ease-standard')).toBe('cubic-bezier(0.4, 0, 0.2, 1)');
  expect(token('--ease-emphasized')).toBe('cubic-bezier(0.2, 0, 0, 1)');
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

test('screen_change_with_view_transitions_updates_in_the_transition', async () => {
  let updated = false;
  await screenChange(() => {
    updated = true;
  }, 'forward');
  expect(updated).toBe(true);
});
