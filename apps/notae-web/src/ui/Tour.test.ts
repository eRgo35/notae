import { flushSync, mount, unmount } from 'svelte';
import { afterEach, expect, test } from 'vitest';
import type { Action } from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
import Tour from './Tour.svelte';

let shown: ReturnType<typeof mount> | null = null;

function render(sent: Action[], language: 'en' | 'pl' = 'en'): HTMLDialogElement {
  setLanguage(language);
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(Tour, { target, props: { send: (action: Action) => sent.push(action) } });
  flushSync();
  return target.querySelector('dialog')!;
}

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  setLanguage('en');
  document.body.replaceChildren();
});

const button = (root: HTMLElement, name: string) =>
  [...root.querySelectorAll('button')].find((b) => b.textContent?.trim() === name);

const title = (dialog: HTMLDialogElement) =>
  document.getElementById(dialog.getAttribute('aria-labelledby')!)?.textContent;

const escape = (dialog: HTMLDialogElement) => {
  dialog.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
  flushSync();
};

const next = (dialog: HTMLDialogElement) => {
  button(dialog, 'Next')!.click();
  flushSync();
};

/** A finger's swipe across the card: towards the start ([forward]) or the end. */
const swipe = (dialog: HTMLDialogElement, forward: boolean) => {
  const card = dialog.querySelector('.middle')!;
  const [from, to] = forward ? [300, 100] : [100, 300];
  const at = (type: string, x: number) =>
    card.dispatchEvent(
      new PointerEvent(type, { clientX: x, clientY: 200, pointerType: 'touch', bubbles: true }),
    );
  at('pointerdown', from);
  at('pointerup', to);
  flushSync();
};

test('tour_four_cards_skip_finishes', () => {
  const sent: Action[] = [];
  const dialog = render(sent);
  // A modal dialog named by its card: what is under it takes no clicks, keys or reading.
  expect(dialog.open).toBe(true);
  expect(dialog.matches(':modal')).toBe(true);
  expect(title(dialog)).toBe('Your library');
  const live = dialog.querySelector('[aria-live=polite]')!;
  expect(live.textContent).toContain('Card 1 of 4');

  const titles = [];
  for (let i = 0; i < 3; i++) {
    next(dialog);
    titles.push(title(dialog));
  }
  expect(titles).toEqual(['Select several', 'Sets', 'Reading']);
  expect(live.textContent).toContain('Card 4 of 4');
  expect(live.textContent).toContain('Reading');
  expect(sent).toEqual([]);

  // Escape returns a card.
  escape(dialog);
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
  button(dialog, 'Skip')!.click();
  expect(sent).toEqual([{ type: 'TourFinished' }]);
});

test('One UI buttons: a flat Skip, the dots and a flat Next in one bar, and no Back button', () => {
  const dialog = render([]);
  for (let i = 0; i < 3; i++) {
    expect(button(dialog, 'Back')).toBeUndefined();
    const bar = dialog.querySelector('.bottom')!;
    const skip = button(dialog, 'Skip')!;
    const nextButton = button(dialog, 'Next')!;
    // In the bar, in this order: Skip, the dots, Next.
    expect([...bar.children]).toEqual([skip, bar.querySelector('.dots'), nextButton]);
    expect(skip.classList.contains('text')).toBe(true);
    expect(nextButton.classList.contains('text')).toBe(true);
    // The chevron is drawn, not spoken.
    expect(nextButton.querySelector('svg')?.getAttribute('aria-hidden')).toBe('true');
    next(dialog);
  }
  expect(button(dialog, 'Back')).toBeUndefined();
});

test('the last card has only the dots and one full-width Done', () => {
  const sent: Action[] = [];
  const dialog = render(sent);
  for (let i = 0; i < 3; i++) next(dialog);
  expect(button(dialog, 'Next')).toBeUndefined();
  expect(button(dialog, 'Skip')).toBeUndefined();
  const done = button(dialog, 'Done')!;
  expect(dialog.querySelector('.dots')).not.toBeNull();
  const room = dialog.querySelector('.bottom')!.getBoundingClientRect();
  expect(done.getBoundingClientRect().width).toBeGreaterThan(room.width * 0.6);
  done.click();
  expect(sent).toEqual([{ type: 'TourFinished' }]);
});

test('the keyboard follows Next to Done and back', () => {
  const dialog = render([]);
  next(dialog);
  next(dialog);
  button(dialog, 'Next')!.focus();
  next(dialog);
  // Next is gone on the last card: the keyboard must not fall to the page under the dialog.
  expect(document.activeElement).toBe(button(dialog, 'Done'));
  escape(dialog);
  expect(document.activeElement).toBe(button(dialog, 'Next'));
});

test('a swipe moves between the cards and never out of the tour', () => {
  const sent: Action[] = [];
  const dialog = render(sent);
  swipe(dialog, false);
  expect(title(dialog)).toBe('Your library');
  swipe(dialog, true);
  expect(title(dialog)).toBe('Select several');
  swipe(dialog, false);
  expect(title(dialog)).toBe('Your library');
  for (let i = 0; i < 4; i++) swipe(dialog, true);
  expect(title(dialog)).toBe('Reading');
  expect(sent).toEqual([]);
});

test('a double Skip finishes the tour once', () => {
  const sent: Action[] = [];
  const dialog = render(sent);
  button(dialog, 'Skip')!.click();
  button(dialog, 'Skip')!.click();
  dialog.close();
  expect(sent).toEqual([{ type: 'TourFinished' }]);
});

test('the pictures are small copies of the real screens, in their words', () => {
  const dialog = render([]);
  const picture = () => dialog.querySelector('.picture')!;
  // The library: its title and count, the filters and the ⋮ menu open.
  expect(picture().classList.contains('library')).toBe(true);
  for (const label of ['All scores', 'All composers', 'Select', 'Layout', 'Settings']) {
    expect(picture().textContent).toContain(label);
  }
  next(dialog);
  // Selecting: the real mode and its bar.
  for (const label of ['2 selected', 'All', 'Favorite', 'Add to set', 'Share', 'Details']) {
    expect(picture().textContent).toContain(label);
  }
  expect(picture().querySelectorAll('.check.on')).toHaveLength(2);
  next(dialog);
  // An open set: its name, date and numbered pieces.
  expect(picture().textContent).toMatch(/3 pieces/);
  expect([...picture().querySelectorAll('.ordinal')].map((o) => o.textContent)).toEqual([
    '1',
    '2',
    '3',
  ]);
  next(dialog);
  // Reading: no chevrons (the viewer has none), the tap edges and the page counter.
  expect(picture().textContent).toContain('2 / 4');
  expect(picture().querySelectorAll('.edge')).toHaveLength(2);
  expect(picture().querySelector('svg')).toBeNull();
  for (const shown of dialog.querySelectorAll('.picture')) {
    expect(shown.getAttribute('aria-hidden')).toBe('true');
  }
});

test('the copy is for a mouse as much as for a finger', () => {
  const dialog = render([]);
  const copy: string[] = [];
  for (let i = 0; i < 4; i++) {
    copy.push(`${title(dialog)} ${dialog.querySelector('#tour-body')?.textContent}`);
    if (i < 3) next(dialog);
  }
  for (const text of copy) expect(text).not.toMatch(/press and hold|\btap\b/i);
  expect(copy[0]).toContain('⋮');
  expect(copy[1]).toContain('Select');
  expect(copy[1]).toContain('⋮');
});

test('in Polish the line view is „Widok nut”, as the viewer names it', () => {
  const dialog = render([], 'pl');
  expect(title(dialog)).toBe('Twoja biblioteka');
  for (let i = 0; i < 3; i++) {
    button(dialog, 'Dalej')!.click();
    flushSync();
  }
  const body = dialog.querySelector('#tour-body')?.textContent;
  expect(body).toContain('Widok nut');
  expect(body).not.toContain('Linia po linii');
  expect(button(dialog, 'Gotowe')).toBeDefined();
});
