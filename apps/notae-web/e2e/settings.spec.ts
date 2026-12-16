import { expect, keepTour, test, type Page } from './fixtures';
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

  await page.getByRole('button', { name: /^About Notae/ }).click();
  await page.getByRole('button', { name: 'Open-source licenses' }).click();
  await expect(page.getByRole('heading', { name: 'Open-source licenses' })).toBeVisible();
  await expect(page.locator('pre').first()).toBeVisible();

  await page.goBack();
  await expect(page.getByRole('heading', { name: 'Settings' })).toBeVisible();
});

test('the tour comes once over a new library, and General shows it again', async ({ page }) => {
  await keepTour(page);
  await imported(page);
  const tour = page.getByRole('dialog');
  await expect(tour).toHaveAccessibleName('Your library');
  // What is under the tour takes no clicks, keys or reading.
  await expect(page.locator('.kept')).toHaveAttribute('inert', '');

  await tour.getByRole('button', { name: 'Next' }).click();
  await expect(tour).toHaveAccessibleName('Press and hold to select');
  await page.keyboard.press('Escape');
  await expect(tour).toHaveAccessibleName('Your library');
  await tour.getByRole('button', { name: 'Skip' }).click();
  await expect(tour).toBeHidden();
  await expect(page.locator('.kept')).not.toHaveAttribute('inert');

  // Shown once: not again after a reload.
  await page.reload();
  await expect(page.locator('.groups li')).toHaveCount(12);
  await expect(tour).toBeHidden();

  await page.getByRole('button', { name: 'Settings' }).click();
  await page.getByRole('button', { name: /^General/ }).click();
  await page.getByRole('button', { name: 'Show the tour' }).click();
  await expect(tour).toHaveAccessibleName('Your library');
  await expect(page.locator('.groups li')).toHaveCount(12);
});
