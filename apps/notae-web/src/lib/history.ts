// The browser's Back as the app's Back. One sentinel history entry sits on top of the page's own:
// Back pops it and closes an open sheet or dialog, else asks the core; when either went back, the
// sentinel goes on again, and when the core had nowhere to go, the browser goes on back, out of the
// app. Escape is the same Back, but never leaves the app, and leaves an open dialog to close itself.
//
// The sentinel goes on at the user's first press, not at start: Firefox and Chrome skip a history
// entry the user never interacted with, so Back would jump over the page's own entry. Escape is not
// such a press: it does not count as the user's activation.

import { closeDialog } from './motion';

const SENTINEL = { notae: 1 };
const FIRST_PRESS = ['pointerdown', 'keydown'] as const;

export function installBack(back: () => Promise<boolean>, win: Window = window): () => void {
  const arm = (event: Event): void => {
    if (event instanceof KeyboardEvent && event.key === 'Escape') return;
    for (const type of FIRST_PRESS) win.removeEventListener(type, arm, true);
    win.history.pushState(SENTINEL, '');
  };
  const popped = async (): Promise<void> => {
    const dialog = win.document.querySelector<HTMLDialogElement>('dialog[open]');
    if (dialog !== null) {
      // As Escape would: a dialog that refuses to cancel (an import under way) stays open.
      if (dialog.dispatchEvent(new Event('cancel', { cancelable: true }))) closeDialog(dialog);
      win.history.pushState(SENTINEL, '');
    } else if (await back()) win.history.pushState(SENTINEL, '');
    else win.history.back();
  };
  const keyDown = (event: KeyboardEvent): void => {
    if (event.key !== 'Escape' || event.defaultPrevented) return;
    if (win.document.querySelector('dialog[open]') !== null) return;
    void back();
  };
  const onPop = () => void popped();
  for (const type of FIRST_PRESS) win.addEventListener(type, arm, true);
  win.addEventListener('popstate', onPop);
  win.addEventListener('keydown', keyDown);
  return () => {
    for (const type of FIRST_PRESS) win.removeEventListener(type, arm, true);
    win.removeEventListener('popstate', onPop);
    win.removeEventListener('keydown', keyDown);
  };
}
