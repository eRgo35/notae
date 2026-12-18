/**
 * The app's motion, the same as Android's NotaeMotion (ui/theme/Motion.kt) and the W4 motion spec (#166), in
 * milliseconds and pixels: [short] for state changes, [medium] for things that move (a sheet, a pane, the rail),
 * [long] for a whole screen; a screen change fades the old screen out in [fadeOut] and the new one in over [fadeIn]
 * with a [shift] slide. look.css has the same numbers as CSS custom properties.
 */
export const motion = {
  short: 120,
  quick: 150,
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

/**
 * Starts the page's scroll-driven animations again (the large title's fold), so each reads the page now. Chromium keeps
 * one where it was when the page scrolled back and stopped scrolling at all within a view transition (a long list
 * scrolled down, then a short section): the large title stayed folded away (#214).
 */
function rereadScroll(): void {
  for (const animation of document.getAnimations()) {
    if (animation.timeline === null || animation.timeline === document.timeline) continue;
    animation.cancel();
    animation.play();
  }
}

/** The screen changes started: only the last one clears the direction it left on the page. */
let changes = 0;

/**
 * How a screen changes (look.css): 'forward' and 'back' along the shared axis (Settings, Search); 'over' slides the new
 * screen in from the right over the old one and 'away' slides the old one off to the right (a score, W1 #214), the
 * whole window, or with '-content' only what is beside the side menu, which stays still (a set); 'fade' cross-fades
 * the content beside the still side menu (the library's sections).
 */
export type ScreenMotion =
  'forward' | 'back' | 'over' | 'away' | 'over-content' | 'away-content' | 'fade';

/**
 * Shows another screen with [update], which must change the page before it returns, moving as [direction] says, with
 * a view transition where the browser has them and look.css's fade in where it does not. Resolves once the page has
 * changed.
 */
export function screenChange(update: () => void, direction: ScreenMotion): Promise<void> {
  const root = document.documentElement;
  const change = ++changes;
  const done = () => {
    if (change !== changes) return;
    delete root.dataset.screenChange;
    root.style.removeProperty('--screen-still');
    rereadScroll();
  };
  // Where the content starts, right of what stays still (look.css [data-screen-still]): a set slides in from the
  // window's edge to there, cut off at it.
  const still = document.querySelector('[data-screen-still]');
  if (direction.endsWith('-content') && still !== null)
    root.style.setProperty('--screen-still', `${still.getBoundingClientRect().right}px`);
  else root.style.removeProperty('--screen-still');
  if (typeof document.startViewTransition === 'function') {
    root.dataset.screenChange = direction;
    const transition = document.startViewTransition(update);
    transition.finished.then(done, done);
    // A transition the browser aborts (the window resized under it, another one started) rejects these; the change
    // still happens, without the animation.
    transition.ready.catch(() => {});
    // A transition the browser skips still runs [update].
    return transition.updateCallbackDone;
  }
  // The attribute the fallback animates by is the direction itself: taken off and put on again, with a style flush
  // between, so a change soon after another fades in again. It goes once the screen is in, also when [update] threw.
  if (root.dataset.screenChange !== undefined) {
    delete root.dataset.screenChange;
    void root.offsetWidth;
  }
  root.dataset.screenChange = direction;
  try {
    update();
    return Promise.resolve();
  } catch (error) {
    return Promise.reject(error instanceof Error ? error : new Error(String(error)));
  } finally {
    setTimeout(done, motion.fadeIn);
  }
}

/**
 * Where each of [elements] in the window is now, for glide(). [elements] are in the order they go down the page (a
 * list, or a grid row by row): the first in the window is found by halving, and only those in it are measured, so a
 * library of thousands costs as much as one screen of it (#166).
 */
export function places(elements: ArrayLike<Element>): Map<Element, DOMRect> {
  const shown = new Map<Element, DOMRect>();
  let [low, high] = [0, elements.length];
  while (low < high) {
    const middle = (low + high) >> 1;
    if (elements[middle]!.getBoundingClientRect().bottom > 0) high = middle;
    else low = middle + 1;
  }
  for (let i = low; i < elements.length; i++) {
    const box = elements[i]!.getBoundingClientRect();
    if (box.top >= window.innerHeight) break;
    shown.set(elements[i]!, box);
  }
  return shown;
}

/**
 * FLIP: each element of [from] that the page moved since places() took it, within the window, is put back where it
 * was and glides to its new place over Medium, emphasized; transforms only, nothing laid out again. One moved out of
 * the window is there at once: gliding out, a `content-visibility: auto` element would be drawn again every frame. With
 * less motion all are there at once.
 */
export function glide(from: Map<Element, DOMRect>): void {
  const ms = duration(motion.medium);
  if (ms === 0) return;
  for (const [element, was] of from) {
    if (!element.isConnected) continue;
    const now = element.getBoundingClientRect();
    if (now.bottom <= 0 || now.top >= window.innerHeight) continue;
    const [dx, dy] = [was.left - now.left, was.top - now.top];
    if (Math.abs(dx) < 1 && Math.abs(dy) < 1) continue;
    element.animate([{ transform: `translate(${dx}px, ${dy}px)` }, { transform: 'none' }], {
      duration: ms,
      easing: 'cubic-bezier(0.22, 0.25, 0, 1)',
    });
  }
}

/**
 * Closes [dialog] as the Android app's do (#214): the reverse of its way in (look.css `dialog-in`), fading and scaling
 * down where it stands over its scrim fading out; with less motion it only fades. The dialog itself closes at once, so
 * its close event, the keyboard going back and whatever its owner does next happen as before; what is seen leaving is a
 * copy of it, over the page (a popover) but out of reach of the pointer, the keyboard and screen readers, taken away
 * once it has gone.
 */
export function closeDialog(dialog: HTMLDialogElement): void {
  if (!dialog.open) return;
  const box = dialog.getBoundingClientRect();
  const copy = dialog.cloneNode(true) as HTMLDialogElement;
  copy.removeAttribute('open');
  copy.removeAttribute('id');
  for (const named of copy.querySelectorAll('[id]')) named.removeAttribute('id');
  copy.inert = true;
  copy.setAttribute('aria-hidden', 'true');
  copy.popover = 'manual';
  copy.classList.add('leaving');
  Object.assign(copy.style, {
    left: `${box.left}px`,
    top: `${box.top}px`,
    width: `${box.width}px`,
    height: `${box.height}px`,
    // A sheet dragged down (Dropdown.svelte): `box` is where it was let go.
    translate: 'none',
  });
  dialog.after(copy);
  dialog.close();
  copy.showPopover();
  const gone = () => copy.remove();
  Promise.all(copy.getAnimations({ subtree: true }).map((animation) => animation.finished)).then(
    gone,
    gone,
  );
}

/**
 * The details pane's way out (Library.svelte's `out:`, #214): its way in (`pane-in`) played backwards, sliding back to
 * the window's edge over Medium, emphasized; with less motion it fades out over Short, as it faded in. It leaves the
 * grid at once, so the list widens under it, and stays where it stood, over the list, until it has gone.
 */
export function paneOut(node: HTMLElement): { duration: number } {
  settle(node);
  const box = node.getBoundingClientRect();
  Object.assign(node.style, {
    position: 'fixed',
    top: `${box.top}px`,
    left: `${box.left}px`,
    width: `${box.width}px`,
    height: `${box.height}px`,
    zIndex: '1',
  });
  const fade = reducedMotion();
  const ms = fade ? motion.short : motion.medium;
  const frames = fade
    ? [{ opacity: 0 }, { opacity: 1 }]
    : [
        { transform: 'translateX(100%)', easing: 'cubic-bezier(0.22, 0.25, 0, 1)' },
        { transform: 'none' },
      ];
  leaving.set(node, node.animate(frames, { duration: ms, direction: 'reverse', fill: 'both' }));
  return { duration: ms };
}

/** The panes on their way out (paneOut()), by their way out. */
const leaving = new WeakMap<HTMLElement, Animation>();

/**
 * The details pane brought back on its way out (Library.svelte's `in:`): details opened again before it has gone keep
 * the same pane, which Svelte cannot set back by itself, as paneOut()'s animation and styles are not its own. It goes
 * back the way it was leaving, from where it is, and keeps none of it after; a new pane does nothing here.
 */
export function paneBack(node: HTMLElement): { duration: number } {
  const animation = leaving.get(node);
  if (animation === undefined) return { duration: 0 };
  animation.reverse();
  animation.finished.then(
    () => settle(node),
    () => {},
  );
  return { duration: 0 };
}

/** Takes off what paneOut() put on [node]. */
function settle(node: HTMLElement): void {
  leaving.get(node)?.cancel();
  leaving.delete(node);
  for (const name of ['position', 'top', 'left', 'width', 'height', 'z-index'])
    node.style.removeProperty(name);
}
