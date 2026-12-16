import { flushSync, mount, unmount } from 'svelte';
import { afterEach, expect, test } from 'vitest';
import type { Action } from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
import Tour from './Tour.svelte';

let shown: ReturnType<typeof mount> | null = null;

function render(sent: Action[]): HTMLDialogElement {
  setLanguage('en');
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(Tour, { target, props: { send: (action: Action) => sent.push(action) } });
  flushSync();
  return target.querySelector('dialog')!;
}

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
});

const button = (root: HTMLElement, name: string) =>
  [...root.querySelectorAll('button')].find((b) => b.textContent?.trim() === name)!;

const title = (dialog: HTMLDialogElement) =>
  document.getElementById(dialog.getAttribute('aria-labelledby')!)?.textContent;

const escape = (dialog: HTMLDialogElement) => {
  dialog.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
  flushSync();
};

test('tour_four_cards_skip_finishes', () => {
  const sent: Action[] = [];
  const dialog = render(sent);
  // A modal dialog named by its card: what is under it takes no clicks, keys or reading.
  expect(dialog.open).toBe(true);
  expect(dialog.matches(':modal')).toBe(true);
  expect(title(dialog)).toBe('Your library');
  expect(button(dialog, 'Back').disabled).toBe(true);
  const live = dialog.querySelector('[aria-live=polite]')!;
  expect(live.textContent).toContain('Card 1 of 4');

  const titles = [];
  for (let i = 0; i < 3; i++) {
    button(dialog, 'Next').click();
    flushSync();
    titles.push(title(dialog));
  }
  expect(titles).toEqual(['Select several', 'Sets', 'Reading']);
  expect(live.textContent).toContain('Card 4 of 4');
  expect(live.textContent).toContain('Reading');
  expect(sent).toEqual([]);

  // Back and Escape return a card each.
  button(dialog, 'Back').click();
  flushSync();
  expect(title(dialog)).toBe('Sets');
  escape(dialog);
  expect(title(dialog)).toBe('Select several');
  // The browser's Back reaches an open dialog as its cancel (lib/history.ts): one card back too.
  expect(dialog.dispatchEvent(new Event('cancel', { cancelable: true }))).toBe(false);
  flushSync();
  expect(title(dialog)).toBe('Your library');
  expect(dialog.open).toBe(true);
  expect(sent).toEqual([]);

  // On the first card Escape finishes the tour, as Skip does.
  escape(dialog);
  expect(sent).toEqual([{ type: 'TourFinished' }]);

  // The tour finishes once, however many ways it is asked to.
  button(dialog, 'Skip').click();
  expect(sent).toEqual([{ type: 'TourFinished' }]);
});

test('a double Skip finishes the tour once', () => {
  const sent: Action[] = [];
  const dialog = render(sent);
  button(dialog, 'Skip').click();
  button(dialog, 'Skip').click();
  dialog.close();
  expect(sent).toEqual([{ type: 'TourFinished' }]);
});

test('Back to the first card keeps the keyboard on Next', () => {
  const dialog = render([]);
  button(dialog, 'Next').click();
  flushSync();
  const back = button(dialog, 'Back');
  back.focus();
  back.click();
  flushSync();
  expect(back.disabled).toBe(true);
  expect(document.activeElement).toBe(button(dialog, 'Next'));
});

test('Next on the last card finishes the tour', () => {
  const sent: Action[] = [];
  const dialog = render(sent);
  for (let i = 0; i < 3; i++) {
    button(dialog, 'Next').click();
    flushSync();
  }
  button(dialog, 'Next').click();
  expect(sent).toEqual([{ type: 'TourFinished' }]);
});

test('the copy is for a mouse as much as for a finger', () => {
  const dialog = render([]);
  const copy: string[] = [];
  for (let i = 0; i < 4; i++) {
    copy.push(`${title(dialog)} ${dialog.querySelector('#tour-body')?.textContent}`);
    if (i < 3) {
      button(dialog, 'Next').click();
      flushSync();
    }
  }
  for (const text of copy) expect(text).not.toMatch(/press and hold|\btap\b/i);
  expect(copy[1]).toContain('Select');
});
