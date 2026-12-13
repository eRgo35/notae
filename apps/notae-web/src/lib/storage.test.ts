import { expect, test } from 'vitest';
import { setLanguage } from './i18n';
import { formatBytes, keepData, needsInstall, storageState } from './storage';

const IPHONE =
  'Mozilla/5.0 (iPhone; CPU iPhone OS 18_2 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.2 Mobile/15E148 Safari/604.1';
const MAC =
  'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.2 Safari/605.1.15';
const ANDROID =
  'Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36';

test('only a Safari tab on an iPhone or iPad needs installing first', () => {
  const base = { maxTouchPoints: 5, displayModeStandalone: false };
  expect(needsInstall({ ...base, userAgent: IPHONE })).toBe(true);
  expect(needsInstall({ ...base, userAgent: IPHONE, standalone: true })).toBe(false);
  expect(needsInstall({ ...base, userAgent: IPHONE, displayModeStandalone: true })).toBe(false);
  // An iPad asking for the desktop site.
  expect(needsInstall({ ...base, userAgent: MAC })).toBe(true);
  expect(needsInstall({ ...base, userAgent: MAC, maxTouchPoints: 0 })).toBe(false);
  expect(needsInstall({ ...base, userAgent: ANDROID })).toBe(false);
});

test('bytes read as the largest whole unit', () => {
  setLanguage('en');
  expect(formatBytes(512)).toBe('512 byte');
  expect(formatBytes(84_000_000)).toBe('84 MB');
  expect(formatBytes(2_500_000_000)).toBe('2.5 GB');
});

test('the estimate and the request to keep go to the browser', async () => {
  const storage = {
    estimate: async () => ({ usage: 10, quota: 100 }),
    persisted: async () => false,
    persist: async () => true,
  } as unknown as StorageManager;
  expect(await storageState(storage)).toEqual({ usage: 10, quota: 100, persisted: false });
  expect(await keepData(storage)).toBe(true);
  expect(await storageState({} as StorageManager)).toBe(null);
  expect(await keepData({} as StorageManager)).toBe(false);
});
