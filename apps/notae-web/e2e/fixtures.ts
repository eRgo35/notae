// Playwright's `test` and `expect`, with a WebKit context that has OPFS: Playwright's WebKit throws
// UnknownError from navigator.storage.getDirectory() in an ephemeral context, so on WebKit each
// test gets a persistent context with its own profile in a temporary folder. WebKit's OPFS flush
// is a real fsync: scripts/check.sh puts that folder on a tmpfs, so a disk busy with other work
// cannot stall the tests.
import { test as base } from '@playwright/test';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

export { expect, type Page } from '@playwright/test';

export const test = base.extend({
  context: async (
    {
      context,
      browserName,
      playwright,
      baseURL,
      serviceWorkers,
      viewport,
      userAgent,
      deviceScaleFactor,
      isMobile,
      hasTouch,
    },
    use,
  ) => {
    if (browserName !== 'webkit') {
      await use(context);
      return;
    }
    const profile = mkdtempSync(join(tmpdir(), 'notae-webkit-'));
    const persistent = await playwright.webkit.launchPersistentContext(profile, {
      baseURL,
      serviceWorkers,
      viewport,
      userAgent,
      deviceScaleFactor,
      isMobile,
      hasTouch,
    });
    await use(persistent);
    await persistent.close();
    rmSync(profile, { recursive: true, force: true });
  },
});
