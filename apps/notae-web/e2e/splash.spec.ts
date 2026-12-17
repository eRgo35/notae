import { expect, test } from './fixtures';

// #177: a first visit downloads the 1.1 MB core before the app can show anything, so index.html draws the splash
// itself, and starts the core's download before any script runs.

test('index.html shows the splash before any script runs', async ({ request }) => {
  const html = await (await request.get('/')).text();
  const splash = html.indexOf('id="splash"');
  expect(splash).toBeGreaterThan(-1);
  // Drawn in #app, before the app's scripts; its look is inline, not in the stylesheet that comes later.
  expect(html.indexOf('id="app"')).toBeLessThan(splash);
  expect(html.slice(splash)).toMatch(/^[^]*?<svg[^]*?Notæ/);
  // The tab shows the name with the ligature (#204).
  expect(html).toMatch(/<title>Notæ<\/title>/);
  expect(html).toMatch(/<style>[^]*?\.splash/);
  // The core's download starts from the page as it is parsed, by a script the CSP lets in by its hash.
  expect(html).toMatch(
    /<script>window\.notaeCore = fetch\("\/assets\/notae_web_bg-[\w-]+\.wasm"\);<\/script>/,
  );
  expect(html).toMatch(/script-src 'self' 'sha256-[\w+/=]+'/);
});

test.describe('without JavaScript', () => {
  test.use({ javaScriptEnabled: false });

  test('the splash shows the icon and the name', async ({ page }) => {
    await page.goto('/');
    await expect(page.locator('#splash svg')).toBeVisible();
    await expect(page.locator('#splash').getByText('Notæ', { exact: true })).toBeVisible();
    // A screen reader reads the word Notae.
    await expect(
      page.locator('#splash').getByRole('img', { name: 'Notae', exact: true }),
    ).toBeVisible();
  });
});

test('the app takes the splash away, and its loading screen looks the same', async ({ page }) => {
  // Holds the core back, so the app's own loading screen stays.
  let release = () => {};
  const held = new Promise<void>((done) => (release = done));
  await page.route(/notae_web_bg-.*\.wasm$/, async (route) => {
    await held;
    await route.continue();
  });
  await page.goto('/');
  const loading = page.locator('main[aria-busy=true]');
  await expect(loading).toBeVisible();
  await expect(page.locator('#splash')).toHaveCount(0);
  await expect(loading.locator('svg')).toBeVisible();
  await expect(loading.getByText('Notæ', { exact: true })).toBeVisible();
  await expect(loading.getByRole('img', { name: 'Notae', exact: true })).toBeVisible();
  await expect(loading.getByRole('status')).toHaveText('Loading library…');
  // Loading.svelte draws the splash's icon, name and line again: the same markup as index.html's.
  const html = await (await page.request.get('/')).text();
  const same = await page.evaluate((html) => {
    const markup = (root: Element) =>
      [...root.children]
        .filter((child) => !child.classList.contains('splash-status'))
        .map((child) => child.outerHTML.replace(/\s+/g, ' ').replace(/> </g, '><'))
        .join('');
    const splash = new DOMParser().parseFromString(html, 'text/html').getElementById('splash')!;
    return markup(splash) === markup(document.querySelector('main.splash')!);
  }, html);
  expect(same).toBe(true);

  release();
  await expect(page.getByRole('button', { name: /^ZIP file/ })).toBeVisible();
  await expect(page.locator('#splash')).toHaveCount(0);
});

test('the core is downloaded once, by the page', async ({ page }) => {
  const refused: string[] = [];
  page.on('console', (message) => {
    if (/Content.Security.Policy|preload/i.test(message.text())) refused.push(message.text());
  });
  await page.goto('/');
  await expect(page.getByRole('button', { name: /^ZIP file/ })).toBeVisible();
  const byPage = await page.evaluate(() =>
    performance.getEntriesByType('resource').map((e) => e.name),
  );
  const workers = await Promise.all(
    page
      .workers()
      .map((worker) =>
        worker.evaluate(() => performance.getEntriesByType('resource').map((e) => e.name)),
      ),
  );
  expect(byPage.filter((name) => name.endsWith('.wasm'))).toHaveLength(1);
  expect(workers.flat().filter((name) => name.endsWith('.wasm'))).toEqual([]);
  expect(refused).toEqual([]);
});

test('the app waits for its stylesheet, which comes after the splash', async ({ page }) => {
  // WebKit runs the app's script without waiting for a stylesheet in the body, as Chrome and Firefox do; laid out
  // unstyled, the library kept wrong measures (browse.spec.ts: the place kept on Back).
  let release = () => {};
  const held = new Promise<void>((done) => (release = done));
  await page.route(/\/assets\/index-[\w-]+\.css$/, async (route) => {
    await held;
    await route.continue();
  });
  await page.goto('/', { waitUntil: 'commit' });
  await expect(page.locator('#splash')).toBeVisible();
  await page.waitForTimeout(1500); // the app's script is in long before this
  await expect(page.locator('#splash')).toBeVisible();
  release();
  await expect(page.locator('#splash')).toHaveCount(0);
});

test('the core starts on a server that sends it without its wasm type', async ({ page }) => {
  // compileStreaming wants application/wasm; a plain static server may send another type.
  await page.route(/notae_web_bg-.*\.wasm$/, async (route) => {
    const response = await route.fetch();
    await route.fulfill({
      body: await response.body(),
      headers: { ...response.headers(), 'content-type': 'application/octet-stream' },
    });
  });
  await page.goto('/');
  await expect(page.getByRole('button', { name: /^ZIP file/ })).toBeVisible();
});
