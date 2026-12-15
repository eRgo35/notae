import { expect, test, type Page } from './fixtures';
import { SAMPLES_PATH } from './samples';

async function imported(page: Page): Promise<void> {
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
  await expect(page.locator('.groups li')).toHaveCount(12);
}

test('the licenses open from Settings and Back returns to it', async ({ page }) => {
  await imported(page);
  await page.getByRole('button', { name: 'Settings' }).click();
  await expect(page.getByText(/^Version \d+\.\d+\.\d+$/)).toBeVisible();

  await page.getByRole('button', { name: 'Open-source licenses' }).click();
  await expect(page.getByRole('heading', { name: 'Open-source licenses' })).toBeVisible();
  await expect(page.locator('pre').first()).toBeVisible();

  await page.goBack();
  await expect(page.getByRole('heading', { name: 'Settings' })).toBeVisible();
});
