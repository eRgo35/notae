import { flushSync, mount, unmount } from 'svelte';
import { expect, test } from 'vitest';
import Blocked from './Blocked.svelte';

test('a double tap on the way out runs it once', () => {
  const target = document.body.appendChild(document.createElement('div'));
  let runs = 0;
  const shown = mount(Blocked, {
    target,
    props: { message: 'Open elsewhere', action: 'Use here', onAction: () => runs++ },
  });
  const button = target.querySelector('button');
  button?.click();
  button?.click();
  flushSync();
  expect(runs).toBe(1);
  expect(button?.disabled).toBe(true);
  unmount(shown);
  target.remove();
});

test('with a title it shows the icon, the title, why, and the way out', () => {
  const target = document.body.appendChild(document.createElement('div'));
  const shown = mount(Blocked, {
    target,
    props: { title: 'Open elsewhere', message: 'One at a time.', action: 'Use it here' },
  });
  const main = target.querySelector('main.screen')!;
  expect([...main.children].map((child) => child.tagName)).toEqual(['IMG', 'H1', 'P', 'BUTTON']);
  expect(main.querySelector('img')?.getAttribute('alt')).toBe('');
  expect(main.querySelector('h1')?.textContent).toBe('Open elsewhere');
  expect(main.querySelector('p')?.textContent).toBe('One at a time.');
  unmount(shown);
  target.remove();
});

test('without a title it is the message alone', () => {
  const target = document.body.appendChild(document.createElement('div'));
  const shown = mount(Blocked, { target, props: { message: 'Reload.', action: null } });
  const main = target.querySelector('main.screen')!;
  expect([...main.children].map((child) => child.tagName)).toEqual(['P']);
  unmount(shown);
  target.remove();
});
