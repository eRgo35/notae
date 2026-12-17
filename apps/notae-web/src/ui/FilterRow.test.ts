import { flushSync, mount, unmount } from 'svelte';
import { afterEach, expect, test, vi } from 'vitest';
import golden from '../lib/core/golden-library.json';
import type { Action, Snapshot } from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
import FilterRow from './FilterRow.svelte';

const snapshot = golden as Snapshot;
let shown: ReturnType<typeof mount> | null = null;

const sectioned: Snapshot = {
  ...snapshot,
  library_layout: {
    scrollbar_step: 10,
    sections: [
      { from: 1, to: 99, name: 'Adwent' },
      { from: 100, to: 199, name: 'Pieśni' },
    ],
  },
  library_section: 1,
  filter_sections: [0, 1],
};

/** A window 600 px wide or more ([wide]), where the choosers drop down, or a phone's, where they are dialogs. */
function windowOf(wide: boolean): void {
  vi.spyOn(window, 'matchMedia').mockImplementation(
    (query: string) =>
      ({
        matches: query.includes('min-width') ? wide : !wide,
        media: query,
        addEventListener: () => {},
        removeEventListener: () => {},
      }) as unknown as MediaQueryList,
  );
}

function render(sent: Action[], shownSnapshot: Snapshot = sectioned, wide = false): HTMLElement {
  windowOf(wide);
  setLanguage('en');
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(FilterRow, {
    target,
    props: { snapshot: shownSnapshot, send: (action: Action) => sent.push(action) },
  });
  // The dialog is bound once the mount's effects ran.
  flushSync();
  return target;
}

afterEach(() => {
  vi.restoreAllMocks();
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
});

const byLabel = (target: HTMLElement, label: string) =>
  target.querySelector<HTMLButtonElement>(`button[aria-label="${label}"]`)!;

/** Opens the chooser behind [label] and picks [choice] in it. */
function choose(target: HTMLElement, label: string, choice: string): void {
  byLabel(target, label).click();
  flushSync();
  const dialog = target.querySelector<HTMLDialogElement>('dialog[open]')!;
  const radio = [...dialog.querySelectorAll('label')].find(
    (l) => l.querySelector('span')?.textContent === choice,
  )!;
  radio.querySelector('input')!.click();
  flushSync();
}

test('filter_row_dispatches_section', () => {
  const sent: Action[] = [];
  const target = render(sent);
  choose(target, 'Choose section, Pieśni', 'Adwent');
  choose(target, 'Choose section, Pieśni', 'All sections');
  expect(sent).toEqual([
    { type: 'SelectLibrarySection', index: 0 },
    { type: 'SelectLibrarySection', index: null },
  ]);
  expect(target.querySelector('dialog[open]')).toBeNull();
  // Each goes to the Worker, which takes only what can be posted.
  expect(() => structuredClone(sent)).not.toThrow();
});

test('no_layout_button_in_filter_row: a library without sections has no section chip', () => {
  const plain = render([], snapshot);
  expect(plain.querySelector('button[aria-label^="Choose section"]')).toBeNull();
});

const recent: Snapshot = {
  ...sectioned,
  section_key: 'recent',
  library_section: null,
  filter_sections: [1],
  filter_composers: [
    { key: 'composer:Bach', name: 'Bach', count: 2 },
    { key: 'composer:Gelineau', name: 'Gelineau', count: 1 },
  ],
  composer_filter: null,
};

test('recent_filters: sections and composers it has, no sort', () => {
  const sent: Action[] = [];
  const target = render(sent, recent);
  expect(
    [...target.querySelectorAll('.filters > button')].map((b) => b.getAttribute('aria-label')),
  ).toEqual(['Choose section, All sections', 'Choose composer, All composers']);
  byLabel(target, 'Choose section, All sections').click();
  flushSync();
  const names = [...target.querySelectorAll('dialog[open] label span')].map((s) => s.textContent);
  expect(names).toEqual(['All sections', 'Pieśni']);
  choose(target, 'Choose section, All sections', 'Pieśni');
  choose(target, 'Choose composer, All composers', 'Gelineau');
  expect(sent).toEqual([
    { type: 'SelectLibrarySection', index: 1 },
    { type: 'SelectComposerFilter', name: 'Gelineau' },
  ]);
});

test('recent_filters: the chosen composer shows on its chip and All composers clears it', () => {
  const sent: Action[] = [];
  const target = render(sent, { ...recent, composer_filter: 'Bach' });
  choose(target, 'Choose composer, Bach', 'All composers');
  expect(sent).toEqual([{ type: 'SelectComposerFilter', name: null }]);
});

test('favorites_filters: the same as All scores', () => {
  const target = render([], { ...recent, section_key: 'favorites' });
  expect(target.querySelector('button[aria-label^="Choose section"]')).not.toBeNull();
  expect(target.querySelector('button[aria-label^="Choose composer"]')).not.toBeNull();
});

test('no_layout_button_in_filter_row: All scores keeps sections, no sort and no layout (#207)', () => {
  const target = render([]);
  expect([...target.querySelectorAll('button')].map((b) => b.getAttribute('aria-label'))).toEqual([
    'Choose section, Pieśni',
  ]);
});

/** The open dropdown's choices: each one's name and whether it is the chosen one. */
const dropped = (target: HTMLElement) =>
  [...target.querySelectorAll<HTMLElement>('[role="menu"] [role="menuitemradio"]')].map((item) => [
    item.querySelector('span')!.textContent,
    item.getAttribute('aria-checked'),
  ]);

test('filter_dropdown: a wide window drops the sections down from their chip (#214)', () => {
  const sent: Action[] = [];
  const target = render(sent, sectioned, true);
  const chip = byLabel(target, 'Choose section, Pieśni');
  expect(chip.getAttribute('aria-haspopup')).toBe('menu');
  chip.click();
  flushSync();
  expect(target.querySelector('dialog[open]')).toBeNull();
  const menu = target.querySelector<HTMLElement>('[role="menu"]')!;
  expect(menu.matches(':popover-open')).toBe(true);
  expect(menu.getAttribute('aria-label')).toBe('Sections');
  expect(chip.getAttribute('aria-expanded')).toBe('true');
  expect(dropped(target)).toEqual([
    ['All sections', 'false'],
    ['Adwent', 'false'],
    ['Pieśni', 'true'],
  ]);
  // The keyboard starts on the chosen one; the look is the ⋮'s.
  expect(document.activeElement?.textContent?.trim()).toBe('Pieśni');
  const look = getComputedStyle(menu);
  expect([look.minWidth, look.borderRadius]).toEqual(['220px', '24px']);
  expect(getComputedStyle(menu.querySelector('[role="menuitemradio"]')!).minHeight).toBe('52px');
  // Under the chip, from its start.
  const [box, at] = [chip.getBoundingClientRect(), menu.getBoundingClientRect()];
  expect(at.top).toBeGreaterThanOrEqual(box.bottom);
  expect(Math.round(at.left)).toBe(Math.max(10, Math.round(box.left)));
  [...menu.querySelectorAll<HTMLElement>('[role="menuitemradio"]')][1]!.click();
  flushSync();
  expect(sent).toEqual([{ type: 'SelectLibrarySection', index: 0 }]);
  expect(target.querySelector('[role="menu"]')).toBeNull();
  expect(document.activeElement).toBe(chip);
});

test('filter_dropdown: the keyboard opens, moves through and closes it', () => {
  const sent: Action[] = [];
  const target = render(sent, sectioned, true);
  const chip = byLabel(target, 'Choose section, Pieśni');
  chip.focus();
  chip.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowDown', bubbles: true }));
  flushSync();
  const key = (name: string) =>
    document.activeElement!.dispatchEvent(
      new KeyboardEvent('keydown', { key: name, bubbles: true }),
    );
  expect(document.activeElement?.textContent?.trim()).toBe('Pieśni');
  key('Home');
  expect(document.activeElement?.textContent?.trim()).toBe('All sections');
  key('ArrowDown');
  expect(document.activeElement?.textContent?.trim()).toBe('Adwent');
  key('End');
  expect(document.activeElement?.textContent?.trim()).toBe('Pieśni');
  key('Escape');
  flushSync();
  expect(target.querySelector('[role="menu"]')).toBeNull();
  expect(document.activeElement).toBe(chip);
  // A press elsewhere closes it too.
  chip.click();
  flushSync();
  document.body.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true }));
  flushSync();
  expect(target.querySelector('[role="menu"]')).toBeNull();
  expect(sent).toEqual([]);
});

test('filter_dropdown: the composers scroll inside it, with their counts', () => {
  const sent: Action[] = [];
  const many = Array.from({ length: 60 }, (_, i) => ({
    key: `composer:C${i}`,
    name: `Composer ${i}`,
    count: i + 1,
  }));
  const target = render(
    sent,
    { ...recent, filter_composers: many, composer_filter: 'Composer 3' },
    true,
  );
  byLabel(target, 'Choose composer, Composer 3').click();
  flushSync();
  const menu = target.querySelector<HTMLElement>('[role="menu"]')!;
  expect(menu.getAttribute('aria-label')).toBe('Composers');
  expect(dropped(target).slice(0, 2)).toEqual([
    ['All composers', 'false'],
    ['Composer 0', 'false'],
  ]);
  expect(dropped(target)[4]).toEqual(['Composer 3', 'true']);
  expect(menu.querySelector('.count')?.textContent).toBe('1');
  // It fits the window and scrolls.
  expect(menu.getBoundingClientRect().bottom).toBeLessThanOrEqual(window.innerHeight);
  expect(menu.scrollHeight).toBeGreaterThan(menu.clientHeight);
  expect(getComputedStyle(menu).overflowY).toBe('auto');
  [...menu.querySelectorAll<HTMLElement>('[role="menuitemradio"]')][0]!.click();
  expect(sent).toEqual([{ type: 'SelectComposerFilter', name: null }]);
});

test('filter_dropdown: a phone keeps the choosers as dialogs, as the Android phone keeps its sheets', () => {
  const target = render([], recent, false);
  byLabel(target, 'Choose section, All sections').click();
  flushSync();
  expect(target.querySelector('[role="menu"]')).toBeNull();
  expect(target.querySelector('dialog[open]')).not.toBeNull();
});
