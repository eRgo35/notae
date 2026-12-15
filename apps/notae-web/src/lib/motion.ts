/**
 * The app's motion, the same as Android's NotaeMotion (ui/theme/Motion.kt) and the W4 motion spec (#166), in
 * milliseconds and pixels: [short] for state changes, [medium] for things that move (a sheet, a pane, the rail),
 * [long] for a whole screen; a screen change fades the old screen out in [fadeOut] and the new one in over [fadeIn]
 * with a [shift] slide. look.css has the same numbers as CSS custom properties.
 */
export const motion = {
  short: 120,
  medium: 220,
  long: 300,
  fadeOut: 90,
  fadeIn: 220,
  shift: 24,
} as const;

/** The system asks for less motion. */
export function reducedMotion(): boolean {
  return matchMedia('(prefers-reduced-motion: reduce)').matches;
}

/** How long a movement of [ms] takes: none at all when the system asks for less motion. */
export function duration(ms: number): number {
  return reducedMotion() ? 0 : ms;
}

/** The screen changes started: only the last one clears the direction it left on the page. */
let changes = 0;

/**
 * Shows another screen with [update], which must change the page before it returns: a shared-axis change, deeper
 * ([direction] 'forward') or back, with a view transition where the browser has them and look.css's fade in where it
 * does not. Resolves once the page has changed.
 */
export function screenChange(update: () => void, direction: 'forward' | 'back'): Promise<void> {
  const root = document.documentElement;
  const change = ++changes;
  root.dataset.screenChange = direction;
  const done = () => {
    if (change === changes) delete root.dataset.screenChange;
  };
  if (typeof document.startViewTransition === 'function') {
    const transition = document.startViewTransition(update);
    transition.finished.then(done, done);
    // A transition the browser skips still runs [update].
    return transition.updateCallbackDone;
  }
  update();
  // The class the fallback animates by is the direction itself; it goes once the screen is in.
  setTimeout(done, motion.fadeIn);
  return Promise.resolve();
}
