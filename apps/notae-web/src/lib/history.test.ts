import { expect, test } from 'vitest';
import { installBack } from './history';

/** A Window with just the history, the open dialog and the listeners installBack uses. */
function fakeWindow() {
  const listeners = new Map<string, Set<EventListener>>();
  let pushes = 0;
  let backs = 0;
  let dialog: HTMLDialogElement | null = null;
  const win = {
    history: {
      pushState: () => void pushes++,
      back: () => void backs++,
    },
    document: { querySelector: () => dialog },
    addEventListener: (type: string, listener: EventListener) =>
      listeners.set(type, (listeners.get(type) ?? new Set()).add(listener)),
    removeEventListener: (type: string, listener: EventListener) =>
      listeners.get(type)?.delete(listener),
  };
  return {
    win: win as unknown as Window,
    fire: (event: Event) => listeners.get(event.type)?.forEach((listener) => listener(event)),
    listening: (type: string) => (listeners.get(type)?.size ?? 0) > 0,
    open: (next: HTMLDialogElement): HTMLDialogElement => (dialog = next),
    pushes: () => pushes,
    backs: () => backs,
  };
}

const settle = () => new Promise((resolve) => setTimeout(resolve));
const key = (name: string) => new KeyboardEvent('keydown', { key: name });
const press = () => new Event('pointerdown');
const pop = () => new Event('popstate');

/** A real dialog, open, that may refuse to cancel as the import dialog does while busy. */
function openDialog(refuse = false): HTMLDialogElement {
  const dialog = document.body.appendChild(document.createElement('dialog'));
  if (refuse) dialog.addEventListener('cancel', (event) => event.preventDefault());
  dialog.show();
  return dialog;
}

test('the sentinel goes on at the first press or key, once, and not at Escape', () => {
  const fake = fakeWindow();
  installBack(async () => true, fake.win);
  expect(fake.pushes()).toBe(0);
  fake.fire(key('Escape'));
  expect(fake.pushes()).toBe(0);
  fake.fire(press());
  fake.fire(key('a'));
  expect(fake.pushes()).toBe(1);
});

test('back that the core handles re-arms the sentinel', async () => {
  const fake = fakeWindow();
  installBack(async () => true, fake.win);
  fake.fire(press());
  expect(fake.pushes()).toBe(1);
  fake.fire(pop());
  await settle();
  expect(fake.pushes()).toBe(2);
  expect(fake.backs()).toBe(0);
});

test('back the core does not handle leaves the app', async () => {
  const fake = fakeWindow();
  installBack(async () => false, fake.win);
  fake.fire(key('a'));
  fake.fire(pop());
  await settle();
  expect(fake.backs()).toBe(1);
  expect(fake.pushes()).toBe(1);
});

test('back closes an open dialog instead of asking the core', async () => {
  const fake = fakeWindow();
  let asked = 0;
  installBack(async () => (asked++, false), fake.win);
  fake.fire(press());
  const dialog = fake.open(openDialog());
  fake.fire(pop());
  await settle();
  expect(dialog.open).toBe(false);
  expect(asked).toBe(0);
  expect(fake.backs()).toBe(0);
  expect(fake.pushes()).toBe(2);
  dialog.remove();
});

test('a dialog that refuses to cancel stays open, and the app stays too', async () => {
  const fake = fakeWindow();
  installBack(async () => false, fake.win);
  fake.fire(press());
  const dialog = fake.open(openDialog(true));
  fake.fire(pop());
  await settle();
  expect(dialog.open).toBe(true);
  expect(fake.backs()).toBe(0);
  expect(fake.pushes()).toBe(2);
  dialog.remove();
});

test('Escape goes back in the app without leaving it', async () => {
  const fake = fakeWindow();
  let asked = 0;
  installBack(async () => (asked++, false), fake.win);
  fake.fire(key('Escape'));
  fake.fire(key('Enter'));
  await settle();
  expect(asked).toBe(1);
  expect(fake.backs()).toBe(0);
});

test('the returned function stops listening', () => {
  const fake = fakeWindow();
  const uninstall = installBack(async () => true, fake.win);
  uninstall();
  for (const type of ['popstate', 'keydown', 'pointerdown']) {
    expect(fake.listening(type)).toBe(false);
  }
});
