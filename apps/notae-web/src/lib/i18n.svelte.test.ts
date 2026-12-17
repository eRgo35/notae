import { flushSync } from 'svelte';
import { afterEach, expect, test, vi } from 'vitest';
import { applyLanguage, language, languageFor, setLanguage, t, tp } from './i18n';

afterEach(() => vi.restoreAllMocks());

test('fills positional arguments', () => {
  setLanguage('en');
  expect(t('link_progress', '1 MB', '5 MB')).toBe('1 MB of 5 MB');
});

test('English plurals and %%', () => {
  setLanguage('en');
  expect(tp('library_scores', 1)).toBe('1 score');
  expect(tp('library_scores', 2)).toBe('2 scores');
  expect(t('viewer_view_percent', 80)).toBe('80%');
});

test('Polish plurals use few and many', () => {
  setLanguage('pl');
  expect(tp('library_scores', 3)).toBe('3 utwory');
  expect(tp('library_scores', 5)).toBe('5 utworów');
});

test('Polish falls back to English for untranslated strings', () => {
  setLanguage('pl');
  expect(t('brand_name')).toBe('Notæ');
  expect(t('zip_choose')).toBe('Wybierz plik ZIP');
});

test('Polish only when pl comes before en', () => {
  expect(languageFor(['pl-PL', 'en-US'])).toBe('pl');
  expect(languageFor(['de-DE', 'pl'])).toBe('pl');
  expect(languageFor(['en-GB', 'pl-PL'])).toBe('en');
  expect(languageFor(['de-DE'])).toBe('en');
});

test('apply_language_empty_follows_the_browser', () => {
  vi.spyOn(navigator, 'languages', 'get').mockReturnValue(['pl-PL', 'en']);
  applyLanguage('en');
  expect(language()).toBe('en');
  applyLanguage('');
  expect(language()).toBe('pl');
  expect(t('settings_sync')).toBe('Synchronizacja');
  applyLanguage('pl');
  vi.spyOn(navigator, 'languages', 'get').mockReturnValue(['en']);
  expect(language()).toBe('pl');
  applyLanguage('');
  expect(language()).toBe('en');
});

test('a new language redraws the texts on show', () => {
  applyLanguage('en');
  const seen: string[] = [];
  const stop = $effect.root(() => {
    $effect(() => void seen.push(t('settings_language')));
  });
  flushSync();
  applyLanguage('pl');
  flushSync();
  stop();
  expect(seen).toEqual(['Language', 'Język']);
});

test('every shown string writes the name Notæ (#204)', async () => {
  const { en, pl } = await import('./strings.gen');
  for (const strings of [en, pl] as Record<string, unknown>[]) {
    const plain = Object.entries(strings)
      .filter(([name]) => name !== 'brand_name_spoken')
      .filter(([, text]) => JSON.stringify(text).includes('Notae'));
    expect(plain).toEqual([]);
  }
});
