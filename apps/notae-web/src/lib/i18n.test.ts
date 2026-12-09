import { expect, test } from 'vitest';
import { languageFor, setLanguage, t, tp } from './i18n';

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
  expect(t('brand_name')).toBe('Notae');
  expect(t('zip_choose')).toBe('Wybierz plik ZIP');
});

test('Polish only when pl comes before en', () => {
  expect(languageFor(['pl-PL', 'en-US'])).toBe('pl');
  expect(languageFor(['de-DE', 'pl'])).toBe('pl');
  expect(languageFor(['en-GB', 'pl-PL'])).toBe('en');
  expect(languageFor(['de-DE'])).toBe('en');
});
