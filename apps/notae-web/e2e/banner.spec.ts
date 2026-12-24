import { expect, test, tourSkipped } from './fixtures';
import { SAMPLES_PATH } from './samples';

// The scan's banner goes by itself some seconds after the import. Nothing may move under a press then (#257).
for (const where of ['Settings', 'the library'])
  test(`nothing in ${where} moves when the banner goes`, async ({ page }) => {
    await page.goto('/');
    await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
    await expect(page.locator('.groups li')).toHaveCount(12, { timeout: 30_000 });
    await tourSkipped(page);
    const settings = where === 'Settings';
    if (settings) await page.getByRole('button', { name: 'Settings' }).click();
    const target = page
      .getByRole('button', { name: settings ? /^Sync/ : /Adeste fideles/ })
      .first();
    const banner = page.locator('section.banner');
    await expect(banner).toBeVisible();
    // Waits for the change of screens to end: until then a press lands on the page, not on the button.
    await target.hover();
    const before = (await target.boundingBox())!;
    // Not on a score: held that long, it would be picked.
    if (settings) await page.mouse.down();
    await expect(banner).toHaveCount(0);
    expect(await target.boundingBox()).toEqual(before);
    if (settings) {
      await page.mouse.up();
      await expect(page.getByRole('region', { name: 'Sync', exact: true })).toBeVisible();
    }
  });
