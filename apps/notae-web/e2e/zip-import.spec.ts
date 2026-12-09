import { expect, test } from '@playwright/test';

const SAMPLES = '../../docs/store/notae-samples.zip';

test('a ZIP file becomes the library and survives a reload', async ({ page }) => {
  await page.goto('/');
  await page.locator('input[type=file]').setInputFiles(SAMPLES);
  await expect(page.getByRole('listitem')).toHaveCount(12);
  await page.reload();
  await expect(page.getByRole('listitem')).toHaveCount(12);
});

test('a text file is refused with the Android message', async ({ page }) => {
  await page.goto('/');
  await page.locator('input[type=file]').setInputFiles('../../docs/store/README.md');
  await expect(page.getByText('This file is not a ZIP.')).toBeVisible();
  await page.getByRole('button', { name: 'Close' }).click();
  await expect(page.getByText('This file is not a ZIP.')).toBeHidden();
  await expect(page.getByRole('button', { name: 'Choose ZIP file' })).toBeVisible();
});
