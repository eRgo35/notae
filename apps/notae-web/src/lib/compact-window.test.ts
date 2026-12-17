import { expect, test, vi } from 'vitest';
import type { Action } from './core/types';
import { watchCompactWindow } from './compact-window';

test('the core hears whether the window is under 600 px wide, now and when that changes (#207)', () => {
  let wide = false;
  let changed = () => {};
  const query = vi.spyOn(window, 'matchMedia').mockImplementation(
    (media: string) =>
      ({
        media,
        get matches() {
          return wide;
        },
        addEventListener: (_: string, listener: () => void) => (changed = listener),
        removeEventListener: () => (changed = () => {}),
      }) as unknown as MediaQueryList,
  );
  const sent: Action[] = [];
  const stop = watchCompactWindow((action) => sent.push(action));
  expect(query).toHaveBeenCalledWith('(min-width: 600px)');
  wide = true;
  changed();
  stop();
  changed();
  expect(sent).toEqual([
    { type: 'SetCompactWindow', compact: true },
    { type: 'SetCompactWindow', compact: false },
  ]);
  query.mockRestore();
});
