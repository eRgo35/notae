import { flushSync, mount, unmount } from 'svelte';
import { afterEach, expect, test, vi } from 'vitest';
import golden from '../lib/core/golden-library.json';
import type { SyncInfo } from '../lib/core/types';
import { setLanguage, t } from '../lib/i18n';
import Setup from './Setup.svelte';

let shown: ReturnType<typeof mount> | null = null;

function render(
  onFolder: (folder: FileSystemDirectoryHandle) => void = () => {},
  onFolderFailed: (error: unknown) => void = () => {},
  onChoose: () => void = () => {},
): HTMLElement {
  setLanguage('en');
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(Setup, {
    target,
    props: {
      setup: { type: 'Unconfigured' },
      sync: golden.sync as SyncInfo,
      syncRefused: null,
      syncHost: {
        send: () => {},
        syncWords: async () => null,
        syncQr: async () => null,
        decodeQr: async () => null,
      },
      onChoose,
      onFolder,
      onFolderFailed,
      onDownload: () => {},
    },
  });
  flushSync();
  return target;
}

/** The card or button whose title is [name]. */
const card = (target: HTMLElement, name: string) =>
  [...target.querySelectorAll('button')].find(
    (b) => b.querySelector('.name')?.textContent?.trim() === name,
  );

const folderButton = (target: HTMLElement) => card(target, t('web_source_folder_title'));

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
  vi.unstubAllGlobals();
  delete (window as { showDirectoryPicker?: unknown }).showDirectoryPicker;
});

test('no folder button without showDirectoryPicker', () => {
  // Chromium defines it on window or its prototype chain; take it away from whichever owns it.
  const owner = [window, Window.prototype].find((o) => Object.hasOwn(o, 'showDirectoryPicker'));
  const saved = owner && Object.getOwnPropertyDescriptor(owner, 'showDirectoryPicker');
  if (owner) Reflect.deleteProperty(owner, 'showDirectoryPicker');
  try {
    expect('showDirectoryPicker' in window).toBe(false);
    expect(folderButton(render())).toBeUndefined();
  } finally {
    if (owner && saved) Object.defineProperty(owner, 'showDirectoryPicker', saved);
  }
});

test('the folder button shows with showDirectoryPicker and sends the picked folder', async () => {
  const handle = { kind: 'directory', name: 'schola' } as FileSystemDirectoryHandle;
  const picker = vi.fn().mockResolvedValue(handle);
  vi.stubGlobal('showDirectoryPicker', picker);
  const sent: FileSystemDirectoryHandle[] = [];
  const button = folderButton(render((f) => sent.push(f)));
  expect(button).toBeDefined();
  button!.click();
  await vi.waitFor(() => expect(sent).toEqual([handle]));
  expect(picker).toHaveBeenCalledWith({ mode: 'read' });
});

test('a cancelled picker sends nothing and shows no error', async () => {
  const picker = vi.fn().mockRejectedValue(new DOMException('', 'AbortError'));
  vi.stubGlobal('showDirectoryPicker', picker);
  const sent: FileSystemDirectoryHandle[] = [];
  const target = render((f) => sent.push(f));
  folderButton(target)!.click();
  await vi.waitFor(() => expect(picker).toHaveBeenCalled());
  await new Promise((resolve) => setTimeout(resolve, 20));
  expect(sent).toEqual([]);
  expect(target.querySelector('.error')).toBeNull();
});

test('a picker failure other than a cancel is reported', async () => {
  const failure = new DOMException('', 'SecurityError');
  vi.stubGlobal('showDirectoryPicker', vi.fn().mockRejectedValue(failure));
  const failed: unknown[] = [];
  folderButton(
    render(
      () => {},
      (e) => failed.push(e),
    ),
  )!.click();
  await vi.waitFor(() => expect(failed).toEqual([failure]));
});

test('welcome_three_sources_and_join_restore', async () => {
  vi.stubGlobal('showDirectoryPicker', vi.fn());
  const chosen: string[] = [];
  const target = render(
    () => {},
    () => {},
    () => chosen.push('file'),
  );
  expect(target.querySelector('h1')?.textContent).toBe('Welcome to Notae');
  const sources = target.querySelector('[aria-labelledby=welcome-sources]')!;
  expect(
    [...sources.querySelectorAll('button .name')].map((name) => name.textContent?.trim()),
  ).toEqual(['Folder on this computer', 'Link', 'ZIP file']);
  const already = target.querySelector('[aria-labelledby=welcome-already]')!;
  expect(
    [...already.querySelectorAll('button .name')].map((name) => name.textContent?.trim()),
  ).toEqual(['Join sync', 'Restore a backup']);

  // Link opens its address field; the ZIP file and a backup (.ntz) take the file chooser.
  expect(target.querySelector('input[inputmode=url]')).toBeNull();
  card(target, 'Link')!.click();
  flushSync();
  expect(target.querySelector('input[inputmode=url]')).not.toBeNull();
  card(target, 'ZIP file')!.click();
  card(target, 'Restore a backup')!.click();
  expect(chosen).toEqual(['file', 'file']);

  // Join sync shows sync's own card in a dialog.
  card(target, 'Join sync')!.click();
  flushSync();
  const dialog = target.querySelector<HTMLDialogElement>('dialog[open]');
  expect(dialog?.textContent).toContain(t('sync_join'));
});
