import { flushSync, mount, unmount } from 'svelte';
import { afterEach, expect, test, vi } from 'vitest';
import { setLanguage, t } from '../lib/i18n';
import LibrarySheet from './LibrarySheet.svelte';

let shown: ReturnType<typeof mount> | null = null;

function render(
  onFolder: (folder: FileSystemDirectoryHandle) => void = () => {},
  onFolderFailed: (error: unknown) => void = () => {},
): HTMLElement {
  setLanguage('en');
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(LibrarySheet, {
    target,
    props: {
      open: false,
      name: 'Scores',
      link: null,
      rescanEnabled: true,
      onClose: () => {},
      onCheck: () => {},
      onStop: () => {},
      onRescan: () => {},
      onChoose: () => {},
      onFolder,
      onFolderFailed,
      onDownload: () => {},
    },
  });
  flushSync();
  return target;
}

const folderButton = (target: HTMLElement) =>
  [...target.querySelectorAll('button')].find(
    (b) => b.textContent?.trim() === t('setup_choose_folder'),
  );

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
