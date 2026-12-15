import { flushSync, mount, tick, unmount } from 'svelte';
import { afterEach, expect, test, vi } from 'vitest';
import type { Action } from '../lib/core/types';
import { setLanguage, t } from '../lib/i18n';
import Licenses from './Licenses.svelte';

let shown: ReturnType<typeof mount> | null = null;

async function render(sent: Action[]): Promise<HTMLElement> {
  setLanguage('en');
  const target = document.body.appendChild(document.createElement('div'));
  shown = mount(Licenses, { target, props: { send: (action: Action) => sent.push(action) } });
  flushSync();
  await vi.waitFor(() => expect(fetchMock).toHaveBeenCalled());
  await tick();
  return target;
}

const fetchMock = vi.fn();

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
  vi.unstubAllGlobals();
  fetchMock.mockReset();
});

test('one block per paragraph, fetched once', async () => {
  fetchMock.mockResolvedValue(new Response('A\n\nB\n\n\nC'));
  vi.stubGlobal('fetch', fetchMock);
  const target = await render([]);
  await vi.waitFor(() => expect(target.querySelectorAll('pre')).toHaveLength(3));
  expect([...target.querySelectorAll('pre')].map((pre) => pre.textContent)).toEqual([
    'A',
    'B',
    'C',
  ]);
  expect(fetchMock).toHaveBeenCalledTimes(1);
  expect(fetchMock).toHaveBeenCalledWith('/third-party-licenses.txt');
  expect(target.querySelector('h1')?.textContent).toBe(t('settings_licenses'));
});

test('back closes the screen', async () => {
  fetchMock.mockResolvedValue(new Response('A'));
  vi.stubGlobal('fetch', fetchMock);
  const sent: Action[] = [];
  const target = await render(sent);
  await vi.waitFor(() => expect(target.querySelectorAll('pre')).toHaveLength(1));
  target.querySelector<HTMLButtonElement>(`button[aria-label="${t('licenses_back')}"]`)!.click();
  expect(sent).toEqual([{ type: 'CloseLicenses' }]);
});

test('a failed fetch leaves the blocks empty', async () => {
  fetchMock.mockRejectedValue(new Error('offline'));
  vi.stubGlobal('fetch', fetchMock);
  const target = await render([]);
  expect(target.querySelectorAll('pre')).toHaveLength(0);
  expect(target.querySelector('h1')).not.toBeNull();
});

test('a non-ok response leaves the blocks empty', async () => {
  fetchMock.mockResolvedValue(new Response('<html>not found</html>', { status: 404 }));
  vi.stubGlobal('fetch', fetchMock);
  const target = await render([]);
  await new Promise((resolve) => setTimeout(resolve, 0));
  await tick();
  expect(target.querySelectorAll('pre')).toHaveLength(0);
  expect(target.querySelector('h1')).not.toBeNull();
});

test('the screen takes the keyboard focus when it opens', async () => {
  fetchMock.mockResolvedValue(new Response('A'));
  vi.stubGlobal('fetch', fetchMock);
  const target = await render([]);
  await vi.waitFor(() => expect(document.activeElement).toBe(target.querySelector('main')));
});
