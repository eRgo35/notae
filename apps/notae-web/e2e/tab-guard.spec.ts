import { expect, test } from './fixtures';

test('first tab shows setup, second tab offers take over', async ({ context }) => {
  const one = await context.newPage();
  await one.goto('/');
  await expect(one.getByRole('button', { name: /^ZIP file/ })).toBeVisible();
  const two = await context.newPage();
  await two.goto('/');
  await expect(two.getByRole('heading', { name: 'Notæ is open in another tab' })).toBeVisible();
  await two.getByRole('button', { name: 'Use it here' }).click();
  await expect(two.getByRole('button', { name: /^ZIP file/ })).toBeVisible();
  await expect(one.getByText('Notæ was opened in another tab.')).toBeVisible();
});

test('take over while the first tab is busy', async ({ context }) => {
  const samples = '../../docs/store/notae-samples.zip';
  const one = await context.newPage();
  await one.goto('/');
  await one.locator('input[type=file][accept*=".zip"]').setInputFiles(samples);
  const two = await context.newPage();
  await two.goto('/');
  await two.getByRole('button', { name: 'Use it here' }).click();
  // Tab one either finished its import before it lost the tab, or it did not and two starts over.
  const choose = two.getByRole('button', { name: /^ZIP file/ });
  await expect(choose.or(two.getByRole('button', { name: 'Library', exact: true }))).toBeVisible();
  if (await choose.isVisible())
    await two.locator('input[type=file][accept*=".zip"]').setInputFiles(samples);
  await expect(two.getByRole('listitem')).toHaveCount(12);
  await one.reload();
  await expect(one.getByRole('heading', { name: 'Notæ is open in another tab' })).toBeVisible();
});

// The screen of a second tab (#214): in the middle of the window, the app's icon, a heading, why, and the way out.
for (const viewport of [
  { width: 1280, height: 800 },
  { width: 390, height: 844 },
]) {
  test(`a second tab says why it waits, in the middle at ${viewport.width} px`, async ({
    context,
  }) => {
    const one = await context.newPage();
    await one.goto('/');
    await expect(one.getByRole('button', { name: /^ZIP file/ })).toBeVisible();
    const two = await context.newPage();
    await two.setViewportSize(viewport);
    await two.goto('/');
    const heading = two.getByRole('heading', { level: 1, name: 'Notæ is open in another tab' });
    await expect(heading).toBeVisible();
    const why = two.getByText('One tab at a time, so your data doesn’t get mixed up.');
    const icon = two.locator('main.screen img');
    const button = two.getByRole('button', { name: 'Use it here' });
    await expect(icon).toBeVisible();
    await two.screenshot({ path: test.info().outputPath(`second-tab-${viewport.width}.png`) });
    const middle = viewport.width / 2;
    const boxes = await Promise.all([icon, heading, why, button].map((l) => l.boundingBox()));
    for (const box of boxes) expect(box!.x + box!.width / 2).toBeCloseTo(middle, 0);
    // In this order, down the page, and the whole of it in the middle of the window's height.
    for (let i = 1; i < boxes.length; i++) expect(boxes[i]!.y).toBeGreaterThan(boxes[i - 1]!.y);
    const top = boxes[0]!.y;
    const bottom = boxes.at(-1)!.y + boxes.at(-1)!.height;
    expect(Math.abs(top - (viewport.height - bottom))).toBeLessThan(4);
    await button.click();
    await expect(two.getByRole('button', { name: /^ZIP file/ })).toBeVisible();
  });
}
