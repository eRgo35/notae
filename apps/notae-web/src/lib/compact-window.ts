import type { Action } from './core/types';

/**
 * Tells the core whether the window is under 600 px wide, now and whenever that changes (#207): until a layout is chosen
 * in ⋮ › View, the core makes the library's Relaxed from 600 px wide and Normal below (CompactWindow.kt
 * on Android). Returns the function that stops listening.
 */
export function watchCompactWindow(send: (action: Action) => void): () => void {
  const wide = matchMedia('(min-width: 600px)');
  const report = () => send({ type: 'SetCompactWindow', compact: !wide.matches });
  report();
  wide.addEventListener('change', report);
  return () => wide.removeEventListener('change', report);
}
