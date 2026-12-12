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
