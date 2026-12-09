// The browser's Back as the app's Back. One sentinel history entry sits on top of the page's own:
// Back pops it and asks the core; when the core went back, the sentinel goes on again, and when it
// had nowhere to go, the browser goes on back, out of the app. Escape is the same Back, but never
// leaves the app, and leaves an open dialog to close itself.
//
// The sentinel goes on at the user's first click or key, not at start: Firefox and Chrome skip
// a history entry the user never interacted with, so Back would jump over the page's own entry.

const SENTINEL = { notae: 1 };
const FIRST_TOUCH = ['click', 'keyup'] as const;

export function installBack(back: () => Promise<boolean>, win: Window = window): () => void {
  const arm = (): void => {
    for (const type of FIRST_TOUCH) win.removeEventListener(type, arm, true);
    win.history.pushState(SENTINEL, '');
  };
  const popped = async (): Promise<void> => {
    if (await back()) win.history.pushState(SENTINEL, '');
    else win.history.back();
  };
  const keyDown = (event: KeyboardEvent): void => {
    if (event.key !== 'Escape' || event.defaultPrevented) return;
    if (win.document.querySelector('dialog[open]') !== null) return;
    void back();
  };
  const onPop = () => void popped();
  for (const type of FIRST_TOUCH) win.addEventListener(type, arm, true);
  win.addEventListener('popstate', onPop);
  win.addEventListener('keydown', keyDown);
  return () => {
    for (const type of FIRST_TOUCH) win.removeEventListener(type, arm, true);
    win.removeEventListener('popstate', onPop);
    win.removeEventListener('keydown', keyDown);
  };
}
