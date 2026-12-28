import { expect, test, type Page } from './fixtures';
import { SAMPLES_PATH } from './samples';

// The ⋮ (More options) next to search (#187, #207): Select, View, Sort (not on Recent) and, without the side panel,
// Settings on every list of scores; View, Sort, Export sets and Settings among the sets. The filter row has no layout
// or sort button.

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

    expect(await menuItems(page)).toEqual(['Select', 'View', 'Sort', ...settings]);
    await go(/^Recent/);
    // Recent keeps the order of opening: no Sort.
    expect(await menuItems(page), 'Recent').toEqual(['Select', 'View', ...settings]);
    await go(/^Favorites/);
    expect(await menuItems(page), 'Favorites').toEqual(['Select', 'View', 'Sort', ...settings]);
    await go(/^Sets/);
    // The Sets screen must be in before its ⋮ is read, or the score tab's menu is still the one there.
    await expect(page.getByRole('heading', { name: 'Sets', exact: true })).toBeVisible();
    expect(await menuItems(page)).toEqual(['View', 'Sort', 'Export sets', ...settings]);
  });
}

test('the filter row has no layout or sort button; View is in the ⋮', async ({ page }) => {
  await imported(page);
  await expect(page.getByRole('button', { name: /^Sort by, / })).toHaveCount(0);
  await expect(page.getByRole('button', { name: /^Layout/ })).toHaveCount(0);

  await page.getByRole('button', { name: 'More options' }).click();
  await page.getByRole('menuitem', { name: 'View' }).click();
  // A window from 600 px wide starts Relaxed until a layout is chosen (#207).
  await expect(page.getByRole('menuitemradio', { name: 'Relaxed' })).toHaveAttribute(
    'aria-checked',
    'true',
  );
  await page.getByRole('menuitemradio', { name: 'Compact' }).click();
  await expect(page.getByRole('menu')).toBeHidden();
  await expect(page.locator('.groups ul.grid')).toHaveCount(0);
  // The keyboard is back on the ⋮.
  await expect(page.getByRole('button', { name: 'More options' })).toBeFocused();
});

test('Sort in the ⋮ orders the scores by title', async ({ page }) => {
  await imported(page);
  await page.getByRole('button', { name: 'More options' }).click();
  await page.getByRole('menuitem', { name: 'Sort' }).click();
  await page.getByRole('menuitemradio', { name: 'Title' }).click();
  await expect(page.getByRole('menu')).toBeHidden();
  await page.getByRole('button', { name: 'More options' }).click();
  await page.getByRole('menuitem', { name: 'Sort' }).click();
  await expect(page.getByRole('menuitemradio', { name: 'Title' })).toHaveAttribute(
    'aria-checked',
    'true',
  );
});

for (const width of [1280, 375]) {
  test(`the ⋮ menu as Samsung Notes draws it at ${width}`, async ({ page }) => {
    await page.setViewportSize({ width, height: 800 });
    await imported(page);
    const more = page.getByRole('button', { name: 'More options' });
    await more.click();
    const menu = page.getByRole('menu');
    // Measured once it has grown in.
    await menu.evaluate((element) => Promise.all(element.getAnimations().map((a) => a.finished)));
    const box = (await menu.boundingBox())!;
    const bar = (await more.boundingBox())!;
    expect(Math.round(box.width)).toBe(220);
    expect(Math.round(width - (box.x + box.width))).toBe(10);
    expect(box.y).toBeGreaterThanOrEqual(bar.y + bar.height);
    expect(box.y).toBeLessThanOrEqual(bar.y + bar.height + 8);
    const row = (await page.getByRole('menuitem', { name: 'View' }).boundingBox())!;
    expect(Math.round(row.height)).toBe(52);
    const style = await menu.evaluate((element) => {
      const css = getComputedStyle(element);
      const item = getComputedStyle(element.querySelector('[role="menuitem"]')!);
      return { radius: css.borderTopLeftRadius, size: item.fontSize };
    });
    expect(style).toEqual({ radius: '24px', size: '15px' });
  });
}

test('Select in the ⋮ starts picking with nothing picked; Escape leaves it', async ({ page }) => {
  await imported(page);
  await page.getByRole('button', { name: 'More options' }).click();
  await page.getByRole('menuitem', { name: 'Select' }).click();

  await expect(page.getByRole('heading', { name: '0 selected' })).toBeVisible();
  await expect(page.getByRole('checkbox', { name: 'All' })).toBeFocused();
  const bar = page.getByRole('toolbar');
  for (const action of await bar.getByRole('button').all()) await expect(action).toBeDisabled();
  await expect(page.locator('[data-selection-id][aria-pressed="false"]')).toHaveCount(12);

  await page.locator('.groups li [data-selection-id]').first().click();
  await expect(page.getByRole('heading', { name: '1 selected' })).toBeVisible();
  await expect(bar.getByRole('button', { name: 'Share' })).toBeEnabled();
  await page.locator('.groups li [data-selection-id]').first().click();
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
  await expect(page.getByRole('menuitem', { name: 'View' })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(page.getByRole('menu')).toBeHidden();
  await expect(more).toBeFocused();
  // The Escape the menu took did not go back out of the library.
  await expect(page.locator('.groups li')).toHaveCount(12);

  await page.keyboard.press('ArrowDown');
  await page.keyboard.press('ArrowDown');
  await page.keyboard.press('Enter');
  // The View menu opens with the keyboard on the current layout.
  await expect(page.getByRole('menuitemradio', { name: 'Relaxed' })).toBeFocused();
});

test('a window under 600 px starts Normal, and a chosen layout stays when it widens (#207)', async ({
  page,
}) => {
  await page.setViewportSize({ width: 375, height: 812 });
  await imported(page);
  await page.getByRole('button', { name: 'More options' }).click();
  await page.getByRole('menuitem', { name: 'View' }).click();
  await expect(page.getByRole('menuitemradio', { name: 'Normal' })).toHaveAttribute(
    'aria-checked',
    'true',
  );
  await page.getByRole('menuitemradio', { name: 'Normal' }).click();

  await page.setViewportSize({ width: 1280, height: 800 });
  await page.getByRole('button', { name: 'More options' }).click();
  await page.getByRole('menuitem', { name: 'View' }).click();
  await expect(page.getByRole('menuitemradio', { name: 'Normal' })).toHaveAttribute(
    'aria-checked',
    'true',
  );
});
