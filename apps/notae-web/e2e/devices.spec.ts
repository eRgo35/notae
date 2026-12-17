import { expect, test, type Page } from './fixtures';
import { SAMPLES_PATH } from './samples';

// Run by the phone and tablet projects only (playwright.config.ts): a touch screen at a real device's size and
// pixel density, where the desktop projects' resized windows don't reach.

/** Nothing on the page scrolls sideways. */
async function fitsWidth(page: Page): Promise<void> {
  const width = page.viewportSize()?.width ?? 0;
  await expect
    .poll(() => page.evaluate(() => document.documentElement.scrollWidth))
    .toBeLessThanOrEqual(width);
}

for (const colorScheme of ['light', 'dark'] as const) {
  test(`the library and a score's details fit the screen, ${colorScheme}`, async ({ page }) => {
    await page.emulateMedia({ colorScheme });
    await page.goto('/');
    await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
    await expect(page.getByRole('status').filter({ hasText: /^Finished:/ })).toBeVisible({
      timeout: 30_000,
    });
    await expect(page.getByRole('listitem')).toHaveCount(12);
    await fitsWidth(page);

    await page.getByRole('listitem').first().getByRole('button').tap();
    const details = page.getByRole('region', { name: 'Score details' });
    await expect(details.getByRole('heading', { name: 'Adeste fideles' })).toBeVisible();
    await fitsWidth(page);

    await page.goBack();
    await expect(details).toBeHidden();
    await expect(page.getByRole('listitem')).toHaveCount(12);
  });
}
