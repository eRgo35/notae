import { mount, unmount } from 'svelte';
import { afterEach, expect, test } from 'vitest';
import type { Action, Banner as BannerState, Failure } from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
import Banner from './Banner.svelte';

let shown: ReturnType<typeof mount> | null = null;

function failed(failure: Failure): BannerState {
  return {
    message: { type: 'Failed', failure },
    busy: false,
    failed: true,
    fraction: null,
    cancel_enabled: false,
    acknowledge_enabled: true,
  };
}

function render(banner: BannerState, sent: Action[]): HTMLElement {
  setLanguage('en');
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(Banner, { target, props: { banner, send: (action: Action) => sent.push(action) } });
  return target;
}

const buttons = (target: HTMLElement) =>
  [...target.querySelectorAll('button')].map((button) => button.textContent?.trim());

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
});

test('a failed scan offers Try again, which dismisses it and scans again', () => {
  const sent: Action[] = [];
  const target = render(failed({ type: 'EnumerationFailed', detail: 'io' }), sent);
  expect(buttons(target)).toEqual(['Try again', 'Dismiss']);
  target.querySelector('button')?.click();
  expect(sent).toEqual([{ type: 'AcknowledgeOperation' }, { type: 'Rescan' }]);
});

test('a database failure offers Try again, other failures only Dismiss', () => {
  const database = { type: 'Database', detail: 'locked' } as const;
  let target = render(failed({ type: 'IndexQuery', index: database }), []);
  expect(buttons(target)).toEqual(['Try again', 'Dismiss']);
  void unmount(shown!);
  document.body.replaceChildren();
  target = render(failed({ type: 'IndexUpdate', index: { type: 'DuplicateNoteId', id: 3 } }), []);
  expect(buttons(target)).toEqual(['Dismiss']);
});
