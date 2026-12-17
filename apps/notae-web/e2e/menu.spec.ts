import { expect, test, type Page } from './fixtures';
import { SAMPLES_PATH } from './samples';

// The ⋮ (More options) next to search (#187): Select, Layout and, without the side panel, Settings on every list of
// scores; Layout, Export sets and Settings among the sets. The filter row has no layout button.

async function imported(page: Page): Promise<void> {
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
  await expect(page.getByRole('status').filter({ hasText: /^Finished:/ })).toBeVisible({
    timeout: 30_000,
  });
  await expect(page.locator('.groups li')).toHaveCount(12);
}

/** The ⋮ menu's items, each name with its value after it. */
async function menuItems(page: Page): Promise<string[]> {
  await page.getByRole('button', { name: 'More options' }).click();
  const menu = page.getByRole('menu');
  await expect(menu).toBeVisible();
  const names = (await menu.getByRole('menuitem').allInnerTexts()).map((text) =>
    text.replace(/\s+/g, ' ').trim(),
  );
  await page.keyboard.press('Escape');
  await expect(menu).toBeHidden();
  return names;
}

for (const [width, wide] of [
  [1280, true],
  [375, false],
] as const) {
  test(`the ⋮ menu's items on each screen at ${width}`, async ({ page }) => {
    await page.setViewportSize({ width, height: 800 });
    await imported(page);
    const settings = wide ? [] : ['Settings'];
    const go = (name: RegExp) => page.getByRole('navigation').getByRole('button', { name }).click();

    expect(await menuItems(page)).toEqual(['Select', 'Layout Normal', ...settings]);
    for (const name of [/^Recent/, /^Favorites/]) {
      await go(name);
      expect(await menuItems(page), String(name)).toEqual(['Select', 'Layout Normal', ...settings]);
    }
    await go(/^Sets/);
    // The Sets screen must be in before its ⋮ is read, or the score tab's menu is still the one there.
    await expect(page.getByRole('heading', { name: 'Sets', exact: true })).toBeVisible();
    expect(await menuItems(page)).toEqual(['Layout Normal', 'Export sets', ...settings]);
  });
}

test('the filter row has no layout button; Layout is in the ⋮', async ({ page }) => {
  await imported(page);
  await expect(page.getByRole('button', { name: /^Sort by, / })).toBeVisible();
  await expect(page.getByRole('button', { name: /^Layout/ })).toHaveCount(0);

  await page.getByRole('button', { name: 'More options' }).click();
  await page.getByRole('menuitem', { name: /^Layout/ }).click();
  await page.getByRole('radio', { name: 'Compact' }).check();
  await expect(page.getByRole('dialog')).toBeHidden();
  await expect(page.locator('.groups ul.grid')).toHaveCount(0);
  // The keyboard is back on the ⋮.
  await expect(page.getByRole('button', { name: 'More options' })).toBeFocused();
  expect(await menuItems(page)).toContain('Layout Compact');
});

test('Select in the ⋮ starts picking with nothing picked; Escape leaves it', async ({ page }) => {
  await imported(page);
  await page.getByRole('button', { name: 'More options' }).click();
  await page.getByRole('menuitem', { name: 'Select' }).click();

  await expect(page.getByRole('heading', { name: '0 selected' })).toBeVisible();
  await expect(page.getByRole('checkbox', { name: 'All' })).toBeFocused();
  const bar = page.getByRole('toolbar');
  for (const action of await bar.getByRole('button').all()) await expect(action).toBeDisabled();
  await expect(page.locator('[data-selection-id][aria-pressed="false"]')).toHaveCount(12);

  await page.locator('[data-selection-id]').first().click();
  await expect(page.getByRole('heading', { name: '1 selected' })).toBeVisible();
  await expect(bar.getByRole('button', { name: 'Share' })).toBeEnabled();
  await page.locator('[data-selection-id]').first().click();
  await expect(page.getByRole('heading', { name: '0 selected' })).toBeVisible();

  await page.keyboard.press('Escape');
  await expect(page.getByRole('heading', { name: /selected$/ })).toBeHidden();
  await expect(page.locator('[data-selection-id][aria-pressed]')).toHaveCount(0);
  await expect(page.locator('.groups li')).toHaveCount(12);
});

test('the ⋮ menu by keyboard: arrows, Enter, and Escape back to the ⋮', async ({ page }) => {
  await imported(page);
  const more = page.getByRole('button', { name: 'More options' });
  await expect(more).toHaveAttribute('aria-haspopup', 'menu');
  await more.focus();
  await page.keyboard.press('Enter');
  await expect(more).toHaveAttribute('aria-expanded', 'true');
  await expect(page.getByRole('menuitem', { name: 'Select' })).toBeFocused();
  await page.keyboard.press('ArrowDown');
  await expect(page.getByRole('menuitem', { name: /^Layout/ })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(page.getByRole('menu')).toBeHidden();
  await expect(more).toBeFocused();
  // The Escape the menu took did not go back out of the library.
  await expect(page.locator('.groups li')).toHaveCount(12);

  await page.keyboard.press('ArrowDown');
  await page.keyboard.press('ArrowDown');
  await page.keyboard.press('Enter');
  await expect(page.getByRole('radio', { name: 'Normal' })).toBeChecked();
});
