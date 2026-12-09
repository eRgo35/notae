import { expect, test } from 'vitest';
import { installBack } from './history';

/** A Window with just the history and the listeners installBack uses. */
function fakeWindow() {
  const listeners = new Map<string, EventListener>();
  let pushes = 0;
  let backs = 0;
  const win = {
    history: {
      pushState: () => void pushes++,
      back: () => void backs++,
    },
    document: { querySelector: () => null },
    addEventListener: (type: string, listener: EventListener) => listeners.set(type, listener),
    removeEventListener: (type: string) => listeners.delete(type),
  };
  return {
    win: win as unknown as Window,
    fire: (type: string, event: object = {}) => listeners.get(type)?.(event as Event),
    listening: (type: string) => listeners.has(type),
    pushes: () => pushes,
    backs: () => backs,
  };
}

const settle = () => new Promise((resolve) => setTimeout(resolve));

test('the sentinel goes on at the first click or key, once', () => {
  const fake = fakeWindow();
  installBack(async () => true, fake.win);
  expect(fake.pushes()).toBe(0);
  fake.fire('click');
  fake.fire('keyup');
  expect(fake.pushes()).toBe(1);
});

test('back that the core handles re-arms the sentinel', async () => {
  const fake = fakeWindow();
  installBack(async () => true, fake.win);
  fake.fire('click');
  expect(fake.pushes()).toBe(1);
  fake.fire('popstate');
  await settle();
  expect(fake.pushes()).toBe(2);
  expect(fake.backs()).toBe(0);
});

test('back the core does not handle leaves the app', async () => {
  const fake = fakeWindow();
  installBack(async () => false, fake.win);
  fake.fire('keyup');
  fake.fire('popstate');
  await settle();
  expect(fake.backs()).toBe(1);
  expect(fake.pushes()).toBe(1);
});

test('Escape goes back in the app without leaving it', async () => {
  const fake = fakeWindow();
  let asked = 0;
  installBack(async () => (asked++, false), fake.win);
  fake.fire('keydown', { key: 'Escape', defaultPrevented: false });
  fake.fire('keydown', { key: 'Enter', defaultPrevented: false });
  await settle();
  expect(asked).toBe(1);
  expect(fake.backs()).toBe(0);
});

test('the returned function stops listening', () => {
  const fake = fakeWindow();
  const uninstall = installBack(async () => true, fake.win);
  uninstall();
  expect(fake.listening('popstate')).toBe(false);
  expect(fake.listening('keydown')).toBe(false);
  expect(fake.listening('click')).toBe(false);
});
