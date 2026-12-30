import { expect, test, type Page } from './fixtures';
import { writeFileSync } from 'node:fs';
import { makeZip } from '../src/worker/zip-test-helpers';
import { SAMPLES_PATH, withLibraryData } from './samples';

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

    await page
      .getByRole('listitem')
      .first()
      .getByRole('button', { name: /^More actions for/ })
      .tap();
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

test('the section and composer choosers: a bottom sheet on a phone, a dropdown on a tablet (#214)', async ({
  page,
}, info) => {
  const scores = [
    ['Bach', 310],
    ['Mozart', 320],
    ['Vivaldi', 405],
  ].map(([composer, number]) => ({
    name: `${composer}.pdf`,
    data: new TextEncoder().encode(`%PDF-1.4 ${composer}`),
    entry: { number: number as number, title: `By ${composer}`, composer: composer as string },
  }));
  const layout = {
    sections: [
      { from: 300, to: 399, name: 'Christmas' },
      { from: 400, to: 499, name: 'Easter' },
    ],
  };
  const zip = info.outputPath('choosers.ntz');
  writeFileSync(zip, await makeZip(await withLibraryData(scores, layout)));
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(zip);
  await expect(page.getByRole('status').filter({ hasText: /^Finished:/ })).toBeVisible({
    timeout: 30_000,
  });
  await expect(page.locator('.groups li')).toHaveCount(3);
  const phone = (page.viewportSize()?.width ?? 0) < 600;

  for (const [chip, title, choice] of [
    [/^Choose section/, 'Sections', 'Easter'],
    [/^Choose composer/, 'Composers', 'Vivaldi'],
  ] as const) {
    const button = page.getByRole('button', { name: chip });
    const shown = await page.locator('.groups li').count();
    await button.tap();
    if (!phone) {
      await expect(page.getByRole('dialog')).toHaveCount(0);
      await page.getByRole('menuitemradio', { name: choice }).tap();
      await expect(page.getByRole('menu')).toBeHidden();
      continue;
    }
    const sheet = page.getByRole('dialog', { name: title });
    await expect(sheet).toBeVisible();
    await sheet.evaluate((el) => el.getAnimations().forEach((a) => a.finish()));
    // On the bottom edge, as wide as the screen.
    const box = (await sheet.boundingBox())!;
    const size = page.viewportSize()!;
    expect(box.y + box.height).toBeCloseTo(size.height, 0);
    expect(box.width).toBeCloseTo(size.width, 0);
    await expect(sheet.getByRole('radio', { checked: true })).toBeFocused();
    await fitsWidth(page);

    // A tap on the scrim above it closes it, and so does Back.
    await page.touchscreen.tap(size.width / 2, 10);
    await expect(sheet).toBeHidden();
    await button.tap();
    await expect(sheet).toBeVisible();
    await page.goBack();
    await expect(sheet).toBeHidden();
    await expect(page.locator('.groups li')).toHaveCount(shown);

    await button.tap();
    await sheet.getByRole('radio', { name: new RegExp(`^${choice}`) }).tap();
    await expect(sheet).toBeHidden();
    await expect(button).toHaveAccessibleName(new RegExp(choice));
  }
  await expect(page.locator('.groups li')).toHaveCount(1);
});

test('a tile held in a set moves with the finger, scrolls the page at its foot, and a quick swipe only scrolls', async ({
  page,
}) => {
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
  await expect(page.getByRole('status').filter({ hasText: /^Finished:/ })).toBeVisible({
    timeout: 30_000,
  });
  // A new set, then all twelve scores into it.
  const dialog = page.getByRole('dialog');
  const section = (name: string) =>
    page.getByRole('navigation').getByRole('button', { name: new RegExp(`^${name}`) });
  await section('Sets').tap();
  await page.getByRole('button', { name: 'New set' }).tap();
  await dialog.getByLabel('Name').fill('Long');
  await dialog.getByRole('button', { name: 'Save set' }).tap();
  await expect(dialog).toBeHidden();
  await section('All').tap();
  await page.getByRole('button', { name: 'More options' }).tap();
  await page.getByRole('menuitem', { name: 'Select' }).tap();
  for (const score of await page.locator('.groups li .row').all()) await score.tap();
  await page.getByRole('toolbar').getByRole('button', { name: 'Add to set' }).tap();
  await dialog.getByRole('button', { name: /Long/ }).tap();
  await expect(dialog).toBeHidden();
  await section('Sets').tap();
  await page.getByRole('button', { name: /^Long/ }).first().tap();
  const tiles = page.locator('ol.grid li');
  await expect(tiles).toHaveCount(12);
  await expect
    .poll(() => page.evaluate(() => document.documentElement.dataset.screenChange ?? null))
    .toBeNull();
  const title = (await tiles.first().locator('.title').textContent())!.trim();
  const box = (await tiles.first().boundingBox())!;
  const x = box.x + box.width / 2;
  const y = box.y + 40;
  const foot = page.viewportSize()!.height - 10;

  const cdp = await page.context().newCDPSession(page);
  const send = (type: 'touchStart' | 'touchMove' | 'touchEnd', at: number) =>
    cdp.send('Input.dispatchTouchEvent', {
      type,
      touchPoints: type === 'touchEnd' ? [] : [{ x, y: at }],
    });

  // Not held: the page scrolls, no tile lifts.
  await send('touchStart', y + 100);
  for (let i = 1; i <= 8; i++) await send('touchMove', y + 100 - i * 10);
  await expect(page.locator('ol.grid li.dragged')).toHaveCount(0);
  await expect.poll(() => page.evaluate(() => window.scrollY)).toBeGreaterThan(0);
  await send('touchEnd', 0);
  // The swipe's last step may still come after a jump back to the top.
  await expect
    .poll(() =>
      page.evaluate(async () => {
        const was = window.scrollY;
        window.scrollTo(0, 0);
        await new Promise((next) => requestAnimationFrame(() => requestAnimationFrame(next)));
        return Math.max(was, window.scrollY);
      }),
    )
    .toBe(0);

  // Held: it lifts, follows the finger to the foot, and the page scrolls on to its end under it.
  await send('touchStart', y);
  await expect(page.locator('ol.grid li.dragged')).toHaveCount(1);
  for (let i = 1; i <= 8; i++) await send('touchMove', y + ((foot - y) * i) / 8);
  await expect
    .poll(() =>
      page.evaluate(
        () => document.documentElement.scrollHeight - window.innerHeight - window.scrollY,
      ),
    )
    .toBeLessThan(2);
  await send('touchEnd', 0);
  await expect(tiles.first()).not.toContainText(title);
  // It landed in the last row, and nothing opened.
  const place = await tiles.evaluateAll(
    (all, title) => all.findIndex((tile) => tile.textContent?.includes(title)),
    title,
  );
  expect(place).toBeGreaterThanOrEqual(8);
  await expect(page.getByRole('heading', { name: 'Long', level: 1 })).toBeVisible();
});
