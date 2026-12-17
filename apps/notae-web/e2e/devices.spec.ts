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

test('the ⋮ next to search: its items, View, and Select with nothing picked (#187, #207)', async ({
  page,
}) => {
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
  await expect(page.getByRole('status').filter({ hasText: /^Finished:/ })).toBeVisible({
    timeout: 30_000,
  });
  await expect(page.getByRole('listitem')).toHaveCount(12);
  // The filter row keeps its chips; the layout and the sort are in the ⋮.
  await expect(page.getByRole('button', { name: /^Layout/ })).toHaveCount(0);

  const more = page.getByRole('button', { name: 'More options' });
  await more.tap();
  const items = page.getByRole('menu').getByRole('menuitem');
  // Settings is in the ⋮ only where the window has no side panel with it.
  const sidePanel = (page.viewportSize()?.width ?? 0) >= 960;
  await expect(items).toHaveText(
    sidePanel ? ['Select', 'View', 'Sort'] : ['Select', 'View', 'Sort', 'Settings'],
  );
  await fitsWidth(page);

  await page.getByRole('menuitem', { name: 'View' }).tap();
  await page.getByRole('menuitemradio', { name: 'Compact' }).tap();
  await expect(page.getByRole('menu')).toBeHidden();
  await expect(page.locator('.groups ul.grid')).toHaveCount(0);

  await more.tap();
  await page.getByRole('menuitem', { name: 'Select' }).tap();
  await expect(page.getByRole('heading', { name: '0 selected' })).toBeVisible();
  for (const action of await page.getByRole('toolbar').getByRole('button').all())
    await expect(action).toBeDisabled();
  await page.locator('[data-selection-id]').first().tap();
  await expect(page.getByRole('heading', { name: '1 selected' })).toBeVisible();
  await fitsWidth(page);

  await page.goBack();
  await expect(page.getByRole('heading', { name: /selected$/ })).toBeHidden();
  await expect(page.getByRole('listitem')).toHaveCount(12);
});

test('Relaxed sets take one column on a phone and two on a tablet (#190)', async ({ page }) => {
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
  await expect(page.getByRole('status').filter({ hasText: /^Finished:/ })).toBeVisible({
    timeout: 30_000,
  });
  await page.getByRole('navigation').getByRole('button', { name: /^Sets/ }).tap();
  for (const name of ['Advent', 'Lent']) {
    await page.getByRole('button', { name: 'New set' }).tap();
    const dialog = page.getByRole('dialog');
    await dialog.getByLabel('Name').fill(name);
    await dialog.getByRole('button', { name: 'Save set' }).tap();
    await expect(dialog).toBeHidden();
    // A new set opens.
    await page.getByRole('button', { name: 'Back to sets' }).tap();
  }
  await page.getByRole('button', { name: 'More options' }).tap();
  await page.getByRole('menuitem', { name: 'View' }).tap();
  await page.getByRole('menuitemradio', { name: 'Relaxed' }).tap();
  await expect(page.getByRole('menu')).toBeHidden();

  const cards = page.locator('ul.cards.relaxed li');
  await expect(cards).toHaveCount(2);
  const [first, second] = [
    (await cards.nth(0).boundingBox())!,
    (await cards.nth(1).boundingBox())!,
  ];
  const phone = (page.viewportSize()?.width ?? 0) < 600;
  // A phone stacks the cards; a tablet sets them side by side.
  if (phone) expect(second.y).toBeGreaterThan(first.y);
  else expect(second.y).toBeCloseTo(first.y, 0);
  await fitsWidth(page);
});
