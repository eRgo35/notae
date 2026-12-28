import { expect, test, type Page, tourSkipped } from './fixtures';
import { SAMPLES_PATH } from './samples';

// The only tests with the service worker (playwright.config.ts blocks it).
test.use({ serviceWorkers: 'allow' });

/** Waits until the service worker is activated, its precache filled. */
const serviceWorkerReady = (page: Page) =>
  page.evaluate(async () => {
    const worker = (await navigator.serviceWorker.ready).active;
    if (worker !== null && worker.state === 'activating') {
      await new Promise((done) => worker.addEventListener('statechange', done, { once: true }));
    }
    return worker?.state;
  });

/** The canvases that hold a drawn page. */
const drawn = (page: Page) =>
  page.evaluate(
    () =>
      [...document.querySelectorAll('.area canvas:not(.cover)')].filter(
        (canvas) => (canvas as HTMLCanvasElement).width > 0,
      ).length,
  );

test('the manifest makes the app installable', async ({ page, request }) => {
  const response = await request.get('/manifest.webmanifest');
  expect(response.ok()).toBe(true);
  const manifest = await response.json();
  expect(manifest.name).toBe('Notæ');
  expect(manifest.short_name).toBe('Notæ');
  expect(manifest.display).toBe('standalone');
  expect(manifest.icons).toContainEqual(
    expect.objectContaining({ src: '/icons/icon-512.png', sizes: '512x512' }),
  );
  expect((await request.get('/icons/icon-512.png')).ok()).toBe(true);

  await page.goto('/');
  await expect(page.locator('link[rel=manifest]')).toHaveAttribute('href', '/manifest.webmanifest');
  expect(await serviceWorkerReady(page)).toBe('activated');
});

test('works offline once the library is in', async ({ page, context }) => {
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
  await expect(page.getByRole('listitem')).toHaveCount(12);
  expect(await serviceWorkerReady(page)).toBe('activated');

  await context.setOffline(true);
  await page.reload();
  await expect(page.getByRole('listitem')).toHaveCount(12);
  await page.getByRole('button', { name: 'More actions for Silent Night' }).click();
  await page.getByRole('button', { name: 'Open score' }).click();
  await expect(page.getByRole('img', { name: 'Page 1 of 1' })).toBeVisible();
  await expect.poll(() => drawn(page)).toBe(1);
});

test('no request leaves the origin', async ({ page, baseURL }) => {
  const origin = new URL(baseURL ?? '').origin;
  const elsewhere: string[] = [];
  page.on('request', (request) => {
    const url = request.url();
    if (url.startsWith('blob:') || url.startsWith('data:')) return;
    if (new URL(url).origin !== origin) elsewhere.push(url);
  });

  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
  await expect(page.getByRole('listitem')).toHaveCount(12);
  await tourSkipped(page);
  await page.keyboard.press('ControlOrMeta+k');
  await page.getByRole('searchbox').fill('silent');
  await expect(page.getByRole('listitem')).toHaveCount(1);
  await page.getByRole('button', { name: 'Silent Night' }).click();
  await page.getByRole('button', { name: 'Open score' }).click();
  await expect.poll(() => drawn(page)).toBe(1);

  expect(elsewhere).toEqual([]);
});

test('Settings opens the license notices the build ships', async ({ page, request }) => {
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
  await expect(page.getByRole('listitem')).toHaveCount(12);
  await page.getByRole('button', { name: 'Settings' }).click();
  await page.getByRole('button', { name: /^About Notæ/ }).click();
  await page.getByRole('button', { name: 'Open-source licenses' }).click();
  await expect(page.getByRole('heading', { name: 'Open-source licenses' })).toBeVisible();
  await expect(page.locator('pre', { hasText: 'svelte' }).first()).toBeAttached();
  const notices = await (await request.get('/third-party-licenses.txt')).text();
  for (const name of ['sqlite-wasm-rs', 'wasm-bindgen', 'pdfjs-dist', 'svelte', 'workbox-core']) {
    expect(notices).toContain(name);
  }
});

test('the page names its icon, so the browser asks for no /favicon.ico', async ({
  page,
  request,
}) => {
  await page.goto('/');
  const href = await page.locator('link[rel=icon]').getAttribute('href');
  expect(href).not.toBeNull();
  expect((await request.get(href!)).ok()).toBe(true);
});
