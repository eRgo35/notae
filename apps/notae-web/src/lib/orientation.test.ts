import { expect, test } from 'vitest';
import { isPortrait } from './orientation.svelte';

test('portrait is taller than wide', () => {
  expect(isPortrait(800, 1200)).toBe(true);
  expect(isPortrait(1600, 1000)).toBe(false);
  expect(isPortrait(1000, 1000)).toBe(false);
});
