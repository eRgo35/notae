import { beforeEach, expect, test } from 'vitest';
import { rowStatusText, setupErrorText, statusText, subtitleText, titleText } from './format';
import type { ScanSummary } from './core/types';
import { setLanguage } from './i18n';

const summary = {
  added: 0,
  updated: 0,
  moved: 0,
  deleted: 0,
  conflicts: 0,
  failures: 0,
  sidecar_ignored: false,
  package_problems: 0,
};

beforeEach(() => setLanguage('en'));

test('a finished scan reads as on Android', () => {
  expect(statusText({ type: 'Finished', summary: { ...summary, added: 2 } })).toBe(
    'Finished: 2 added',
  );
  expect(statusText({ type: 'Finished', summary: { ...summary, moved: 1, failures: 3 } })).toBe(
    'Finished: 1 moved, 3 unreadable files',
  );
  expect(statusText({ type: 'Finished', summary: { ...summary, conflicts: 1, failures: 1 } })).toBe(
    'Finished: 1 number conflict, 1 unreadable file',
  );
  expect(statusText({ type: 'Finished', summary })).toBe('Finished: No changes');
  expect(statusText({ type: 'Finished', summary: { ...summary, sidecar_ignored: true } })).toBe(
    "Finished: No changes\nThe library's .notae file could not be read; scanned without it.",
  );
});

test('a finished scan says how many problems the package has', () => {
  const finished = (counts: Partial<ScanSummary>) =>
    statusText({ type: 'Finished', summary: { ...summary, ...counts } });
  expect(finished({ added: 2, package_problems: 1 })).toBe(
    'Finished: 2 added\nThis package has 1 problem. Its scores still open.',
  );
  expect(finished({ sidecar_ignored: true, package_problems: 3 })).toBe(
    "Finished: No changes\nThe library's .notae file could not be read; scanned without it." +
      '\nThis package has 3 problems. Its scores still open.',
  );
  setLanguage('pl');
  expect(finished({ package_problems: 3 })).toContain(
    '\nTa paczka ma 3 problemy. Utwory nadal się otwierają.',
  );
});

test('the other banner phases', () => {
  expect(statusText({ type: 'ScanningLibrary' })).toBe('Scanning library…');
  expect(statusText({ type: 'Indexing', total: 1 })).toBe('Indexing 1 PDF…');
  expect(statusText({ type: 'ReadingText', completed: 3, total: 12 })).toBe(
    'Reading PDF text and thumbnails: 3 of 12',
  );
  expect(
    statusText({
      type: 'Failed',
      failure: { type: 'IndexUpdate', index: { type: 'DuplicateNoteId', id: 7 } },
    }),
  ).toBe('Another score already has the number 7.');
});

test('a row status has text only when something is wrong', () => {
  expect(rowStatusText('Ready')).toBe('');
  expect(rowStatusText('TextPending')).toBe('');
  expect(rowStatusText('InvalidPdf')).toBe('Invalid PDF');
});

test('setup errors', () => {
  expect(setupErrorText({ type: 'Other', detail: 'full' })).toBe(
    'Notæ could not open your library: full',
  );
});

test('titles and subtitles', () => {
  expect(titleText({ type: 'All' })).toBe('All scores');
  expect(titleText({ type: 'Composer', name: 'Bach' })).toBe('Bach');
  expect(subtitleText({ type: 'Scores', count: 12 })).toBe('12 scores');
  expect(subtitleText({ type: 'Sets', count: 1 })).toBe('1 set');
  expect(subtitleText({ type: 'Sets', count: 2 })).toBe('2 sets · recently edited first');
  expect(subtitleText({ type: 'Sets', count: 2 }, 'Custom')).toBe('2 sets');
  expect(subtitleText({ type: 'Set', date: null, pieces: 9, notes: 1 })).toBe('9 pieces · 1 note');
  expect(subtitleText({ type: 'Set', date: '2026-03-29', pieces: 0, notes: 0 })).toBe(
    'Mar 29, 2026',
  );
});
