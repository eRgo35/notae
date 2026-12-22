// Playwright's `test` and `expect`, with a WebKit context that has OPFS: Playwright's WebKit throws
// UnknownError from navigator.storage.getDirectory() in an ephemeral context, so on WebKit each
// test gets a persistent context with its own profile in a temporary folder. WebKit's OPFS flush
// is a real fsync: scripts/check.sh puts that folder on a tmpfs, so a disk busy with other work
// cannot stall the tests. `otherContext` is a second browser, with its own data.
//
// The first-run tour comes over the library once a library is in. Every page skips it whenever it is in the way
// (a locator handler); a test of the tour itself takes the handler away with `keepTour`. A page that skipped it more
// than once fails the test: once finished, the tour must not come back.
import {
  expect,
  test as base,
  type BrowserContext,
  type BrowserContextOptions,
  type BrowserType,
  type Page,
} from '@playwright/test';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

export { expect, type Page } from '@playwright/test';

const tour = (page: Page) => page.locator('dialog.tour');

/** Each page's handler that skips the tour, once registered. */
const skipping = new WeakMap<Page, Promise<void>>();

/** How many times each page skipped the tour. */
const skipped = new WeakMap<Page, number>();

/** Skips the tour in every page of [context] when it comes; the returned check fails a page that skipped it twice. */
function skipTour(context: BrowserContext): () => void {
  const pages: Page[] = [];
  context.on('page', (page) => {
    pages.push(page);
    skipping.set(
      page,
      page.addLocatorHandler(tour(page), async () => {
        skipped.set(page, (skipped.get(page) ?? 0) + 1);
        await tour(page).locator('button.skip').click();
      }),
    );
  });
  return () => {
    for (const page of pages) {
      const times = skipped.get(page) ?? 0;
      if (times > 1) throw new Error(`The tour came ${times} times in ${page.url()}, not once`);
    }
  };
}

/**
 * Waits until the tour has come over the library in [page] and was skipped. It comes a moment after the scores, and takes
 * the keys pressed then: a test that presses one first thing after an import waits for this.
 */
export async function tourSkipped(page: Page): Promise<void> {
  // The assertion runs the handler, which a poll of the count alone would not.
  await expect(async () => {
    await expect(page.locator('body')).toBeVisible();
    expect(skipped.get(page) ?? 0).toBe(1);
  }).toPass();
}

/** Lets the tour stay in [page], for a test of it. */
export async function keepTour(page: Page): Promise<void> {
  await skipping.get(page);
  await page.removeLocatorHandler(tour(page));
}

async function withWebkitProfile(
  webkit: BrowserType,
  options: BrowserContextOptions,
  use: (context: BrowserContext) => Promise<void>,
): Promise<void> {
  const profile = mkdtempSync(join(tmpdir(), 'notae-webkit-'));
  const persistent = await webkit.launchPersistentContext(profile, options);
  await use(persistent);
  await persistent.close();
  rmSync(profile, { recursive: true, force: true });
}

export const test = base.extend<{
  contextSettings: BrowserContextOptions;
  otherContext: BrowserContext;
}>({
  contextSettings: async (
    { baseURL, serviceWorkers, viewport, userAgent, deviceScaleFactor, isMobile, hasTouch },
    use,
  ) => {
    await use({
      baseURL,
      serviceWorkers,
      viewport,
      userAgent,
      deviceScaleFactor,
      isMobile,
      hasTouch,
    });
  },
  context: async ({ context, browserName, playwright, contextSettings }, use) => {
    if (browserName === 'webkit')
      await withWebkitProfile(playwright.webkit, contextSettings, async (persistent) => {
        const once = skipTour(persistent);
        await use(persistent);
        once();
      });
    else {
      const once = skipTour(context);
      await use(context);
      once();
    }
  },
  otherContext: async ({ browser, browserName, playwright, contextSettings }, use) => {
    if (browserName === 'webkit') {
      await withWebkitProfile(playwright.webkit, contextSettings, async (persistent) => {
        const once = skipTour(persistent);
        await use(persistent);
        once();
      });
      return;
    }
    const context = await browser.newContext(contextSettings);
    const once = skipTour(context);
    await use(context);
    await context.close();
    once();
  },
});
