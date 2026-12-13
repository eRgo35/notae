import { expect, test } from './fixtures';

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

test('take over while the first tab is busy', async ({ context }) => {
  const samples = '../../docs/store/notae-samples.zip';
  const one = await context.newPage();
  await one.goto('/');
  await one.locator('input[type=file][accept*=".zip"]').setInputFiles(samples);
  const two = await context.newPage();
  await two.goto('/');
  await two.getByRole('button', { name: 'Use here' }).click();
  // Tab one either finished its import before it lost the tab, or it did not and two starts over.
  const choose = two.getByRole('button', { name: 'Choose ZIP file' });
  await expect(choose.or(two.getByRole('button', { name: 'Library', exact: true }))).toBeVisible();
  if (await choose.isVisible())
    await two.locator('input[type=file][accept*=".zip"]').setInputFiles(samples);
  await expect(two.getByRole('listitem')).toHaveCount(12);
  await one.reload();
  await expect(one.getByText('Notae is open in another tab.')).toBeVisible();
});
