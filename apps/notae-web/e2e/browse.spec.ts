import { expect, test } from '@playwright/test';
import { SAMPLES_PATH } from './samples';

test('search finds a score by title and back returns to the library', async ({ page }) => {
  await page.goto('/');
  await page.locator('input[type=file]').setInputFiles(SAMPLES_PATH);
  await expect(page.getByRole('listitem')).toHaveCount(12);

  await page.keyboard.press('ControlOrMeta+k');
  await page.getByRole('searchbox').fill('freude');
  await expect(page.getByRole('listitem')).toHaveCount(1);
  await page.getByRole('button', { name: 'Ode an die Freude' }).click();
  await expect(page.getByRole('heading', { name: 'Ode an die Freude' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Open score' })).toBeVisible();

  await page.goBack();
  await expect(page.getByRole('heading', { name: 'Ode an die Freude' })).toBeHidden();
  await expect(page.getByRole('searchbox')).toHaveValue('freude');
  await expect(page.getByRole('listitem')).toHaveCount(1);

  await page.goBack();
  await expect(page.getByRole('searchbox')).toBeHidden();
  await expect(page.getByRole('listitem')).toHaveCount(12);
  await expect(page.getByRole('button', { name: 'Search' })).toBeFocused();
});

test('a row shows its details, and steps to the next score', async ({ page }) => {
  await page.setViewportSize({ width: 375, height: 740 });
  await page.goto('/');
  await page.locator('input[type=file]').setInputFiles(SAMPLES_PATH);
  await page.getByRole('button', { name: 'Switch to list view' }).click();
  await expect(page.getByRole('button', { name: 'Switch to grid view' })).toBeVisible();

  await page.getByRole('listitem').first().getByRole('button').click();
  const details = page.getByRole('region', { name: 'Score details' });
  await expect(details.getByRole('heading', { name: 'Adeste fideles' })).toBeVisible();
  await details.getByRole('button', { name: 'Next score' }).click();
  await expect(details.getByRole('heading', { name: 'Old Hundredth' })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(details).toBeHidden();
  await expect(page.getByRole('listitem')).toHaveCount(12);
  // The keyboard is back on the score whose details were open.
  await expect(page.getByRole('listitem').nth(1).getByRole('button')).toBeFocused();
});

test('browser Back closes the Library sheet and stays in the library', async ({ page }) => {
  await page.goto('/');
  await page.locator('input[type=file]').setInputFiles(SAMPLES_PATH);
  await expect(page.getByRole('listitem')).toHaveCount(12);
  await page.getByRole('button', { name: 'Library', exact: true }).click();
  await expect(page.getByRole('dialog')).toBeVisible();

  await page.goBack();
  await expect(page.getByRole('dialog')).toBeHidden();
  await expect(page.getByRole('listitem')).toHaveCount(12);
  await expect(page.getByRole('button', { name: 'Search' })).toBeVisible();
});
