import { expect, test } from '@playwright/test';

test('first tab shows setup, second tab offers take over', async ({ context }) => {
  const one = await context.newPage();
  await one.goto('/');
  await expect(one.getByRole('button', { name: 'Choose ZIP file' })).toBeVisible();
  const two = await context.newPage();
  await two.goto('/');
  await expect(two.getByText('Notae is open in another tab.')).toBeVisible();
  await two.getByRole('button', { name: 'Use here' }).click();
  await expect(two.getByRole('button', { name: 'Choose ZIP file' })).toBeVisible();
  await expect(one.getByText('Notae was opened in another tab.')).toBeVisible();
});

// Task 8 adds the ZIP import control this test needs.
test.fixme('take over while the first tab is busy', async () => {
  // Tab one starts importing the samples ZIP; tab two takes over during the unpack; two reaches
  // Library with 12 rows after its own import or the old library; a reload of one shows
  // "open in another tab".
});
