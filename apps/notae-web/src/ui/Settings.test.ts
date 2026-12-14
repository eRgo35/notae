import { flushSync, mount, tick, unmount } from 'svelte';
import { afterEach, expect, test } from 'vitest';
import golden from '../lib/core/golden-library.json';
import type { Action, Snapshot } from '../lib/core/types';
import { setLanguage } from '../lib/i18n';
import type { StorageState } from '../lib/storage';
import Settings from './Settings.svelte';

const snapshot = golden as Snapshot;
let shown: ReturnType<typeof mount> | null = null;

async function render(
  sent: Action[],
  shownSnapshot: Snapshot,
  storage: StorageState | null,
  install = false,
  kept: string[] = [],
): Promise<HTMLElement> {
  setLanguage('en');
  const target = document.body.appendChild(document.createElement('div'));
  let state = storage;
  shown = mount(Settings, {
    target,
    props: {
      snapshot: shownSnapshot,
      send: (action: Action) => sent.push(action),
      onLibrary: () => kept.push('library'),
      storage: async () => state,
      keep: async () => {
        kept.push('keep');
        state = state === null ? null : { ...state, persisted: true };
        return true;
      },
      install,
    },
  });
  flushSync();
  await tick();
  await new Promise((resolve) => setTimeout(resolve));
  return target;
}

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
});

const button = (target: HTMLElement, name: string) =>
  [...target.querySelectorAll('button')].find((b) => b.textContent?.trim() === name)!;

test('export, import and the outcome of each', async () => {
  const sent: Action[] = [];
  const target = await render(
    sent,
    {
      ...snapshot,
      settings: {
        ...snapshot.settings,
        export: { type: 'Exported' },
        import_status: { type: 'Failed', error: { type: 'NotNotae' } },
      },
    },
    null,
  );
  expect(target.textContent).toContain('Favorites and sets exported');
  expect(target.textContent).toContain('Could not import sets: this is not a Notae sets file');
  button(target, 'Export sets').click();
  button(target, 'Import sets').click();
  target.querySelectorAll<HTMLInputElement>('input[type=radio]')[1]!.click();
  expect(sent).toEqual([
    { type: 'ExportSets' },
    { type: 'ImportRequested' },
    { type: 'SetOpenScoresIn', choice: 'SystemApp' },
  ]);
});

test('storage use, and Keep data asks the browser', async () => {
  const kept: string[] = [];
  const target = await render(
    [],
    snapshot,
    { usage: 84_000_000, quota: 2_000_000_000, persisted: false },
    false,
    kept,
  );
  expect(target.textContent).toContain('84 MB used, 2 GB available');
  expect(target.textContent).toContain('The browser may clear');
  button(target, 'Keep data').click();
  await new Promise((resolve) => setTimeout(resolve));
  flushSync();
  expect(kept).toEqual(['keep']);
  expect(target.textContent).toContain('The browser keeps Notae’s data.');
  expect(target.textContent).not.toContain('Add Notae to the Home Screen');
});

test('a Safari tab on an iPhone is told to install first', async () => {
  const target = await render([], snapshot, null, true);
  expect(target.textContent).toContain('add Notae to the Home Screen first');
});

test('Native notation is a switch with its hint, as the layout has it', async () => {
  const sent: Action[] = [];
  const nativeSwitch = (target: HTMLElement) =>
    target.querySelector<HTMLInputElement>('input[role=switch]')!;
  let target = await render(sent, snapshot, null);
  const off = nativeSwitch(target);
  expect(off.checked).toBe(false);
  expect(off.labels?.[0]?.textContent).toContain('Native notation');
  const hint = document.getElementById(off.getAttribute('aria-describedby')!);
  expect(hint?.textContent).toBe(
    "Open scores line by line, in the app's colours, when the library has them",
  );
  off.click();
  expect(sent).toEqual([{ type: 'SetNativeNotation', on: true }]);

  void unmount(shown!);
  document.body.replaceChildren();
  target = await render(
    sent,
    { ...snapshot, layout: { ...snapshot.layout, native_notation: true } },
    null,
  );
  const on = nativeSwitch(target);
  expect(on.checked).toBe(true);
  on.click();
  expect(sent.at(-1)).toEqual({ type: 'SetNativeNotation', on: false });
});
