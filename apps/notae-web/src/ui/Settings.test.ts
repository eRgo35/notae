import { flushSync, mount, tick, unmount } from 'svelte';
import { afterEach, expect, test, vi } from 'vitest';
import { page } from 'vitest/browser';
import golden from '../lib/core/golden-library.json';
import type { Action, Snapshot } from '../lib/core/types';
import { setLanguage, t } from '../lib/i18n';
import type { LinkStatus } from '../lib/protocol';
import type { StorageState } from '../lib/storage';
import Settings from './Settings.svelte';

const snapshot = golden as Snapshot;
let shown: ReturnType<typeof mount> | null = null;

type Options = {
  storage?: StorageState | null;
  install?: boolean;
  kept?: string[];
  link?: LinkStatus | null;
  width?: number;
  /** Reads the browser's own estimate, not [storage]. */
  browserStorage?: boolean;
};

async function render(
  sent: Action[],
  shownSnapshot: Snapshot,
  {
    storage = null,
    install = false,
    kept = [],
    link = null,
    width = 1280,
    browserStorage = false,
  }: Options = {},
): Promise<HTMLElement> {
  await page.viewport(width, 800);
  setLanguage('en');
  const target = document.body.appendChild(document.createElement('div'));
  let state = storage;
  shown = mount(Settings, {
    target,
    props: {
      snapshot: shownSnapshot,
      send: (action: Action) => sent.push(action),
      library: {
        link,
        check: () => kept.push('check'),
        stop: () => kept.push('stop'),
        chooseZip: () => kept.push('zip'),
        folder: () => kept.push('folder'),
        folderFailed: () => kept.push('folder failed'),
        download: (url: string) => kept.push(`download ${url}`),
      },
      ...(browserStorage ? {} : { storage: async () => state }),
      keep: async () => {
        kept.push('keep');
        state = state === null ? null : { ...state, persisted: true };
        return true;
      },
      install,
      syncRefused: null,
      syncHost: {
        send: () => {},
        syncWords: async () => null,
        syncQr: async () => null,
        decodeQr: async () => null,
      },
    },
  });
  flushSync();
  await tick();
  await new Promise((resolve) => setTimeout(resolve));
  flushSync();
  return target;
}

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
  vi.restoreAllMocks();
});

const button = (target: HTMLElement, name: string) =>
  [...target.querySelectorAll('button')].find((b) => b.textContent?.trim() === name)!;

/** The list's entry whose first line is [name]. */
const entry = (target: HTMLElement, name: string) =>
  [...target.querySelectorAll<HTMLButtonElement>('nav.list button')].find(
    (b) => b.querySelector('.name')?.textContent?.trim() === name,
  )!;

/** The page's row (a button) whose first line is [name]. */
const row = (target: HTMLElement, name: string) =>
  [...target.querySelectorAll<HTMLButtonElement>('.page button')].find(
    (b) => b.querySelector('.name')?.textContent?.trim() === name,
  );

const pageTitle = (target: HTMLElement) => target.querySelector('.page h2')?.textContent?.trim();

async function open(target: HTMLElement, name: string): Promise<void> {
  entry(target, name).click();
  flushSync();
  await tick();
}

test('settings_list_and_page_side_by_side_at_1280', async () => {
  const target = await render([], snapshot);
  const list = target.querySelector<HTMLElement>('nav.list')!;
  const shownPage = target.querySelector<HTMLElement>('.page')!;
  expect(shownPage).not.toBeNull();
  // The entries in their groups, the first chosen when Settings opens, its page beside the list.
  expect(
    [...list.querySelectorAll('.group')].map((group) =>
      [...group.querySelectorAll('button .name')].map((name) => name.textContent?.trim()),
    ),
  ).toEqual([
    ['Library', 'Sync'],
    ['Opening scores', 'Library view', 'Language'],
    ['Backup'],
    ['About Notæ'],
  ]);
  expect(entry(target, 'Library').getAttribute('aria-current')).toBe('page');
  expect(pageTitle(target)).toBe('Library');
  expect(list.getBoundingClientRect().right).toBeLessThanOrEqual(
    shownPage.getBoundingClientRect().left,
  );
  expect(entry(target, 'About Notæ').querySelector('.value')?.textContent).toBe(
    `Version ${__NOTAE_VERSION__} · Tour`,
  );
  expect(entry(target, 'Language').querySelector('.value')?.textContent).toBe('System default');
  expect(entry(target, 'Backup').querySelector('.value')?.textContent).toBe('Sets and favorites');
  expect(entry(target, 'Sync').textContent).toContain('Off');

  await open(target, 'Sync');
  expect(pageTitle(target)).toBe('Sync');
  expect(entry(target, 'Sync').getAttribute('aria-current')).toBe('page');
  expect(entry(target, 'Library').getAttribute('aria-current')).toBeNull();
});

test('a narrow window shows the list, then the chosen page with its own Back', async () => {
  const target = await render([], snapshot, { width: 700 });
  expect(target.querySelector('.page')).toBeNull();
  await open(target, 'Backup');
  expect(target.querySelector('nav.list')).toBeNull();
  expect(pageTitle(target)).toBe('Backup');
  // The keyboard goes into the page, and back to its entry when the page closes.
  const back = target.querySelector<HTMLButtonElement>(
    `button[aria-label="${t('web_settings_back')}"]`,
  )!;
  expect(document.activeElement).toBe(back);
  back.click();
  flushSync();
  await tick();
  expect(target.querySelector('.page')).toBeNull();
  expect(target.querySelector('nav.list')).not.toBeNull();
  expect(document.activeElement).toBe(entry(target, 'Backup'));
});

test('Escape after a click on a narrow page goes back to the list', async () => {
  const target = await render([], snapshot, { width: 700 });
  await open(target, 'Sync');
  document.activeElement!.dispatchEvent(
    new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }),
  );
  flushSync();
  await tick();
  expect(target.querySelector('.page')).toBeNull();
  expect(document.activeElement).toBe(entry(target, 'Sync'));
});

test('back() closes a narrow page first, and leaves the rest to the app', async () => {
  const target = await render([], snapshot, { width: 700 });
  const settings = shown as { back: () => boolean };
  expect(settings.back()).toBe(false);
  await open(target, 'About Notæ');
  expect(settings.back()).toBe(true);
  flushSync();
  expect(target.querySelector('.page')).toBeNull();
  expect(settings.back()).toBe(false);
});

test('a wide window leaves back() to the app', async () => {
  await render([], snapshot);
  expect((shown as { back: () => boolean }).back()).toBe(false);
});

test('library_page_shows_only_chosen_source', async () => {
  const kept: string[] = [];
  const link: LinkStatus = {
    url: 'https://czyz.icu/nutki-nightly.zip',
    checkedAt: Date.now(),
    result: 'up_to_date',
    read: 0,
    total: 0,
  };
  const target = await render([], snapshot, { link, kept });
  expect(entry(target, 'Library').textContent).toContain('Link · czyz.icu/nutki-nightly.zip');
  const radios = [...target.querySelectorAll<HTMLInputElement>('.page input[type=radio]')];
  const checked = radios.find((radio) => radio.checked);
  expect(checked?.labels?.[0]?.textContent).toContain('Link');
  expect(target.textContent).toContain('https://czyz.icu/nutki-nightly.zip');
  // The card holds the choice and the address only; Updates is a group of rows under it.
  const card = target.querySelector('.page [role=radiogroup]')!;
  expect(card.querySelector('button')).toBeNull();
  const titles = [...target.querySelectorAll('.page h3')].map((h) => h.textContent?.trim());
  expect(titles).toEqual(['Where the scores come from', 'Updates', 'Status']);
  const check = row(target, 'Check for updates')!;
  expect(check.querySelector('.value')?.textContent).toBe('Up to date · checked just now');
  expect(row(target, 'Stop updating')!.querySelector('.value')?.textContent).toBe(
    'Keep the scores, forget the link',
  );
  check.click();
  // Stop updating asks first (#212): Cancel keeps the link, Stop updating in the dialog forgets it.
  row(target, 'Stop updating')!.click();
  flushSync();
  const ask = [...target.querySelectorAll('dialog')].find((d) => d.open)!;
  expect(ask.textContent).toContain('Stop updating?');
  expect(ask.textContent).toContain('The scores stay; the link is forgotten.');
  button(ask, 'Cancel').click();
  flushSync();
  expect(ask.open).toBe(false);
  expect(kept).toEqual(['check']);
  row(target, 'Stop updating')!.click();
  flushSync();
  button(ask, 'Stop updating').click();
  flushSync();
  expect(ask.open).toBe(false);
  expect(button(target, t('zip_choose'))).toBeUndefined();

  // Another source shows its own options, and the link's go.
  const zip = radios.find((radio) => radio.labels?.[0]?.textContent?.includes('ZIP file'))!;
  zip.click();
  flushSync();
  expect(row(target, 'Check for updates')).toBeUndefined();
  expect(zip.checked).toBe(false);
  expect(checked?.checked).toBe(true);
  button(target, t('zip_choose')).click();
  expect(kept).toEqual(['check', 'stop', 'zip']);
});

test('the library says which release it is', async () => {
  const layout = { release: 2026123001, scrollbar_step: 10, sections: [] };
  const target = await render([], { ...snapshot, library_layout: layout });
  expect(target.textContent).toMatch(/nothing to fix\s+· release 2026123001/);
});

test('a check says Checking… and waits', async () => {
  const link: LinkStatus = {
    url: 'https://czyz.icu/nutki',
    checkedAt: Date.now(),
    result: 'checking',
    read: 0,
    total: 0,
  };
  const target = await render([], snapshot, { link });
  const check = row(target, 'Check for updates')!;
  expect(check.querySelector('.value')?.textContent).toBe('Checking…');
  expect(check.disabled).toBe(true);
});

test('without a link the library is stored in this browser, and Link offers its address field', async () => {
  const target = await render([], snapshot);
  // A ZIP and a folder are both copied in once: which one it was is not known, so no source is checked.
  expect(entry(target, 'Library').querySelector('.value')?.textContent).toBe(
    'Stored in this browser · Samples',
  );
  const radios = [...target.querySelectorAll<HTMLInputElement>('.page input[type=radio]')];
  expect(radios.some((radio) => radio.checked)).toBe(false);
  expect(target.querySelector('.page input[inputmode=url]')).toBeNull();
  // Picking a source shows its options; the radio is checked only once the library changes.
  const linkRadio = radios.find((radio) => radio.labels?.[0]?.textContent?.includes('Link'))!;
  linkRadio.click();
  flushSync();
  expect(target.querySelector('.page input[inputmode=url]')).not.toBeNull();
  expect(radios.some((radio) => radio.checked)).toBe(false);
});

test('a library without a name shows no empty name', async () => {
  const target = await render([], {
    ...snapshot,
    settings: { ...snapshot.settings, library_name: null },
  });
  expect(entry(target, 'Library').querySelector('.value')?.textContent).toBe(
    'Stored in this browser',
  );
});

test('storage_line_shows_usage', async () => {
  vi.spyOn(navigator.storage, 'estimate').mockResolvedValue({
    usage: 412_000_000,
    quota: 2_000_000_000,
  });
  vi.spyOn(navigator.storage, 'persisted').mockResolvedValue(true);
  const target = await render([], snapshot, { browserStorage: true });
  await vi.waitFor(() => expect(target.textContent).toContain('412 MB used, 2 GB available'));
  const line = [...target.querySelectorAll('.page .row')].find((row) =>
    row.textContent?.includes('Stored in this browser'),
  );
  expect(line?.textContent).toContain('412 MB used, 2 GB available');
});

test('Keep data asks the browser', async () => {
  const kept: string[] = [];
  const target = await render([], snapshot, {
    storage: { usage: 84_000_000, quota: 2_000_000_000, persisted: false },
    kept,
  });
  expect(target.textContent).toContain('84 MB used, 2 GB available');
  expect(target.textContent).toContain('The browser may clear');
  button(target, 'Keep data').click();
  await new Promise((resolve) => setTimeout(resolve));
  flushSync();
  expect(kept).toEqual(['keep']);
  expect(target.textContent).toContain('The browser keeps Notæ’s data.');
  expect(target.textContent).not.toContain('Add Notæ to the Home Screen');
});

test('a Safari tab on an iPhone is told to install first', async () => {
  const target = await render([], snapshot, { install: true });
  expect(target.textContent).toContain('add Notæ to the Home Screen first');
});

test('opening_scores_segmented_sends_actions', async () => {
  const sent: Action[] = [];
  const target = await render(sent, snapshot);
  expect(entry(target, 'Opening scores').textContent).toContain('Notæ');
  await open(target, 'Opening scores');
  const group = target.querySelector('.page [role=radiogroup]')!;
  const segments = [...group.querySelectorAll<HTMLInputElement>('input[type=radio]')];
  expect(segments.map((segment) => segment.labels?.[0]?.textContent?.trim())).toEqual([
    'Notæ',
    'Line by line',
    'Other app',
  ]);
  expect(segments.map((segment) => segment.checked)).toEqual([true, false, false]);
  segments[1]!.click();
  segments[2]!.click();
  segments[0]!.click();
  const white = target.querySelector<HTMLInputElement>('.page input[role=switch]')!;
  expect(white.labels?.[0]?.textContent).toContain('White page');
  white.click();
  const taps = target.querySelectorAll<HTMLInputElement>('.page input[role=switch]')[1]!;
  expect(taps.labels?.[0]?.textContent).toContain('Tap the sides to turn');
  taps.click();
  expect(sent).toEqual([
    { type: 'SetOpenScoresIn', choice: 'Notae' },
    { type: 'SetNativeNotation', on: true },
    { type: 'SetOpenScoresIn', choice: 'SystemApp' },
    { type: 'SetOpenScoresIn', choice: 'Notae' },
    { type: 'SetNativeNotation', on: false },
    { type: 'SetWhitePaper', on: !snapshot.layout.white_paper },
    { type: 'SetEdgeTaps', on: false },
  ]);
});

test('Line by line is chosen while native notation is on', async () => {
  const target = await render([], {
    ...snapshot,
    layout: { ...snapshot.layout, native_notation: true },
  });
  expect(entry(target, 'Opening scores').textContent).toContain('Line by line');
});

test('Library view chooses the layout', async () => {
  const sent: Action[] = [];
  const target = await render(sent, snapshot);
  await open(target, 'Library view');
  const segments = [...target.querySelectorAll<HTMLInputElement>('.page input[type=radio]')];
  expect(segments.map((segment) => segment.labels?.[0]?.textContent?.trim())).toEqual([
    'Compact',
    'Normal',
    'Relaxed',
  ]);
  segments[2]!.click();
  expect(sent).toEqual([{ type: 'SetLibraryView', view: 'Relaxed' }]);
});

test('export, import and the outcome of each', async () => {
  const sent: Action[] = [];
  const target = await render(sent, {
    ...snapshot,
    settings: { ...snapshot.settings, export: null, import_status: null, last_export: null },
  });
  await open(target, 'Backup');
  expect(target.querySelector('.page')?.textContent).toContain(
    'Sets, their notes and favorites, saved to a file you keep.',
  );
  expect(row(target, 'Export sets and favorites')!.querySelector('.value')?.textContent).toBe(
    'Not exported yet',
  );
  expect(row(target, 'Import sets and favorites')!.querySelector('.value')?.textContent).toBe(
    'From a file exported on any device',
  );
  row(target, 'Export sets and favorites')!.click();
  row(target, 'Import sets and favorites')!.click();
  expect(sent).toEqual([{ type: 'ExportSets' }, { type: 'ImportRequested' }]);
});

test('Backup shows the last export date, and how the last export or import went wrong', async () => {
  const exported = Date.UTC(2026, 11, 2, 12);
  const target = await render([], {
    ...snapshot,
    settings: {
      ...snapshot.settings,
      export: { type: 'Exported' },
      import_status: { type: 'Failed', error: { type: 'NotNotae' } },
      last_export: exported,
    },
  });
  await open(target, 'Backup');
  const day = new Intl.DateTimeFormat('en', { dateStyle: 'medium' }).format(exported);
  expect(row(target, 'Export sets and favorites')!.querySelector('.value')?.textContent).toBe(
    `Save to a file · last export ${day}`,
  );
  const imported = row(target, 'Import sets and favorites')!.querySelector('.value')!;
  expect(imported.textContent).toBe('Could not import sets: this is not a Notæ sets file');
  expect(imported.classList.contains('error')).toBe(true);
});

test('language_choice_dispatches_set_language_chosen', async () => {
  const sent: Action[] = [];
  const target = await render(sent, { ...snapshot, language: 'pl' });
  setLanguage('en');
  await open(target, 'Language');
  const group = target.querySelector('.page [role=radiogroup]')!;
  const radios = [...group.querySelectorAll<HTMLInputElement>('input[type=radio]')];
  expect(
    radios.map((radio) => radio.labels?.[0]?.querySelector('.name')?.textContent?.trim()),
  ).toEqual(['System default', 'Polski', 'English']);
  // System default says which language the browser has.
  const system = new Intl.DisplayNames([navigator.language], { type: 'language' }).of(
    navigator.language.split('-')[0]!,
  )!;
  expect(radios[0]!.labels?.[0]?.textContent).toContain(system);
  expect(radios.map((radio) => radio.checked)).toEqual([false, true, false]);
  radios[2]!.click();
  radios[1]!.click();
  radios[0]!.click();
  expect(sent).toEqual([
    { type: 'SetLanguage', tag: 'en', chosen: true },
    { type: 'SetLanguage', tag: 'pl', chosen: true },
    { type: 'SetLanguage', tag: '', chosen: true },
  ]);
});

test('about_show_tour_sends', async () => {
  const sent: Action[] = [];
  const target = await render(sent, snapshot);
  // On About, as on Android; the tour shows over the library, so Settings closes.
  await open(target, 'About Notæ');
  expect(row(target, 'Show the tour')!.querySelector('.value')?.textContent).toBe(
    'A short walk through the app',
  );
  row(target, 'Show the tour')!.click();
  expect(sent).toEqual([{ type: 'ShowTour' }, { type: 'CloseSettings' }]);
});

test('the About page keeps what it had and opens the privacy policy and the licenses', async () => {
  const sent: Action[] = [];
  const target = await render(sent, snapshot);
  await open(target, 'About Notæ');
  // Shown as Notæ, read as the word Notae (#204).
  expect(target.querySelector('.page h2')?.getAttribute('aria-label')).toBe('About Notae');
  // Nothing that was there goes (#212): the local note, the version and the two links; Show the tour comes under it.
  const page = target.querySelector('.page')!;
  expect(page.textContent).toContain(`Version ${__NOTAE_VERSION__}`);
  expect(page.textContent).toContain(t('settings_local_note'));
  button(page as HTMLElement, t('settings_privacy_policy')).click();
  button(page as HTMLElement, t('settings_licenses')).click();
  expect(sent).toEqual([{ type: 'OpenPrivacyPolicy' }, { type: 'OpenLicenses' }]);
  const cards = [...page.querySelectorAll('.card')];
  expect(cards.findIndex((c) => c.textContent?.includes('Show the tour'))).toBeGreaterThan(
    cards.findIndex((c) => c.textContent?.includes(t('settings_privacy_policy'))),
  );
});

test("a page's title and its cards start on one left edge", async () => {
  const target = await render([], snapshot);
  for (const name of ['Library', 'Backup', 'About Notæ']) {
    await open(target, name);
    const title = target.querySelector('.page h2')!.getBoundingClientRect().left;
    const card = target.querySelector('.page .card')!.getBoundingClientRect().left;
    expect(card).toBe(title);
  }
});
