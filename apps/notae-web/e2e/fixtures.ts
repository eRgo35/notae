// Playwright's `test` and `expect`, with a WebKit context that has OPFS: Playwright's WebKit throws
// UnknownError from navigator.storage.getDirectory() in an ephemeral context, so on WebKit each
// test gets a persistent context with its own profile in a temporary folder. WebKit's OPFS flush
// is a real fsync: scripts/check.sh puts that folder on a tmpfs, so a disk busy with other work
// cannot stall the tests. `otherContext` is a second browser, with its own data.
import {
  test as base,
  type BrowserContext,
  type BrowserContextOptions,
  type BrowserType,
} from '@playwright/test';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

export { expect, type Page } from '@playwright/test';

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
    if (browserName === 'webkit') await withWebkitProfile(playwright.webkit, contextSettings, use);
    else await use(context);
  },
  otherContext: async ({ browser, browserName, playwright, contextSettings }, use) => {
    if (browserName === 'webkit') {
      await withWebkitProfile(playwright.webkit, contextSettings, use);
      return;
    }
    const context = await browser.newContext(contextSettings);
    await use(context);
    await context.close();
  },
});
