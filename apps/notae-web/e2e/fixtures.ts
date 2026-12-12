// Playwright's `test` and `expect`, with a WebKit context that has OPFS: Playwright's WebKit throws
// UnknownError from navigator.storage.getDirectory() in an ephemeral context, so on WebKit each
// test gets a persistent context with its own profile in the test's output folder.
import { test as base } from '@playwright/test';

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
    info,
  ) => {
    if (browserName !== 'webkit') {
      await use(context);
      return;
    }
    const persistent = await playwright.webkit.launchPersistentContext(info.outputPath('profile'), {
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
  },
});
