// Playwright's `test` and `expect`, with a WebKit context that has OPFS: Playwright's WebKit throws
// UnknownError from navigator.storage.getDirectory() in an ephemeral context, so on WebKit each
// test gets a persistent context with its own profile in a temporary folder. WebKit's OPFS flush
// is a real fsync: scripts/check.sh puts that folder on a tmpfs, so a disk busy with other work
// cannot stall the tests. `otherContext` is a second browser, with its own data.
//
// The first-run tour comes over the library once a library is in. Every page skips it whenever it is in the way
// (a locator handler); a test of the tour itself takes the handler away with `keepTour`.
import {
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

/** Skips the tour in every page of [context] when it comes. */
function skipTour(context: BrowserContext): void {
  context.on('page', (page) => {
    skipping.set(
      page,
      page.addLocatorHandler(tour(page), () => tour(page).locator('button.skip').click()),
    );
  });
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
        skipTour(persistent);
        await use(persistent);
      });
    else {
      skipTour(context);
      await use(context);
    }
  },
  otherContext: async ({ browser, browserName, playwright, contextSettings }, use) => {
    if (browserName === 'webkit') {
      await withWebkitProfile(playwright.webkit, contextSettings, async (persistent) => {
        skipTour(persistent);
        await use(persistent);
      });
      return;
    }
    const context = await browser.newContext(contextSettings);
    skipTour(context);
    await use(context);
    await context.close();
  },
});
