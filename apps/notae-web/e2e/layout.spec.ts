import { expect, test, type Page } from './fixtures';
import { readFileSync, writeFileSync } from 'node:fs';
import { makeZip } from '../src/worker/zip-test-helpers';
import { SAMPLES_PATH, withLibraryData } from './samples';

/** Imports the sample library and waits for its scan to end. */
async function imported(page: Page, path = SAMPLES_PATH, count = 12): Promise<void> {
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(path);
  await expect(page.getByRole('status').filter({ hasText: /^Finished:/ })).toBeVisible({
    timeout: 30_000,
  });
  await expect(page.locator('.groups li')).toHaveCount(count);
}

/** The page is no wider than the window: nothing scrolls sideways. */
async function fitsWidth(page: Page, width: number): Promise<void> {
  await expect
    .poll(() => page.evaluate(() => document.documentElement.scrollWidth))
    .toBeLessThanOrEqual(width);
}

for (const [width, height] of [
  [1440, 900],
  [1280, 800],
  [960, 720],
] as const) {
  test(`the folded rail at ${width} shows every section's icon at full size`, async ({ page }) => {
    await page.setViewportSize({ width, height });
    await imported(page);
    await page.getByRole('button', { name: 'Hide sidebar' }).click();
    const rail = page.locator('nav.sidebar.rail');
    await expect(rail).toBeVisible();
    for (const name of ['All scores', 'Recent', 'Favorites', 'Sets', 'Settings']) {
      const icon = rail.getByRole('button', { name, exact: true }).locator('svg');
      await expect
        .poll(async () => Math.round((await icon.boundingBox())?.width ?? 0), { message: name })
        .toBe(24);
    }
  });
}

for (const width of [960, 1200]) {
  test(`the library at ${width} with the pane open lays out beside the pane`, async ({ page }) => {
    await page.setViewportSize({ width, height: 800 });
    await imported(page);
    await page.locator('[data-selection-id]').first().click();
    const pane = page.locator('aside.pane');
    await expect(pane.getByRole('region', { name: 'Score details' })).toBeVisible();
    await expect
      .poll(async () => Math.round((await pane.boundingBox())?.x ?? 0) + 1)
      .toBeGreaterThan(width - 450);
    // Measured once the scores have glided to their places beside the pane.
    const reach = () =>
      page.evaluate(() => {
        const list = document.querySelector<HTMLElement>('main.list')!;
        const paneLeft = document.querySelector('aside.pane')!.getBoundingClientRect().left;
        // The list's own box, and whatever in it reaches further. Only what is drawn: a score below the window is
        // skipped (content-visibility: auto), and WebKit keeps the box it had before the pane opened (#192).
        let right = list.getBoundingClientRect().right;
        for (const element of list.querySelectorAll('.top *, .groups li')) {
          const box = element.getBoundingClientRect();
          if (box.top < window.innerHeight) right = Math.max(right, box.right);
        }
        return Math.max(right - paneLeft, list.scrollWidth - list.clientWidth);
      });
    await expect.poll(reach).toBeLessThanOrEqual(0.5);
  });
}

for (const [width, height] of [
  [960, 1500],
  [1500, 960],
] as const) {
  const portrait = height > width;
  test(`a score's details at ${width}x${height} are ${portrait ? 'the sheet' : 'the pane'} (#211)`, async ({
    page,
  }) => {
    await page.setViewportSize({ width, height });
    await imported(page);
    await page.locator('[data-selection-id]').first().click();
    // A portrait window never has the side pane, however wide; the sidebar stays.
    const shown = page.locator(portrait ? '.sheet' : 'aside.pane');
    await expect(shown.getByRole('region', { name: 'Score details' })).toBeVisible();
    await expect(page.locator(portrait ? 'aside.pane' : '.sheet')).toHaveCount(0);
    await expect(page.locator('nav.sidebar')).toBeVisible();
    await fitsWidth(page, width);
  });
}

test('nothing is wider than a 375 px window: library, details, set and settings', async ({
  page,
}, info) => {
  await page.setViewportSize({ width: 375, height: 812 });
  // Sections and composers, so the filter row has all its chips.
  const fake = (title: string, number: number, composer: string) => ({
    name: `${title}.pdf`,
    data: new TextEncoder().encode(`%PDF-1.4 ${title}`),
    entry: { number, title, composer },
  });
  const scores = [
    {
      name: 'Lines.pdf',
      data: readFileSync('e2e/lines.pdf'),
      entry: { number: 1, title: 'Lines', composer: 'Johann Sebastian Bach' },
    },
    fake('Kyrie', 310, 'Wolfgang Amadeus Mozart'),
    fake('Gloria', 320, 'Antonio Vivaldi'),
    fake('Sanctus', 405, 'Giovanni Pierluigi da Palestrina'),
  ];
  const layout = {
    sections: [
      { from: 300, to: 399, name: 'Boże Narodzenie' },
      { from: 400, to: 499, name: 'Wielkanoc i Zesłanie Ducha Świętego' },
    ],
  };
  const zip = info.outputPath('schola.ntz');
  writeFileSync(zip, await makeZip(await withLibraryData(scores, layout)));
  await imported(page, zip, 4);
  await expect(page.getByRole('button', { name: /^Choose section/ })).toBeVisible();
  await fitsWidth(page, 375);

  // The details sheet: its actions in the window.
  await page.locator('[data-selection-id]').filter({ hasText: 'Lines' }).click();
  const details = page.getByRole('region', { name: 'Score details' });
  await expect(details.getByRole('heading', { name: 'Lines' })).toBeVisible();
  await fitsWidth(page, 375);
  for (const button of await details.getByRole('button').all()) {
    if (!(await button.isVisible())) continue;
    const box = await button.boundingBox();
    expect(
      box!.x + box!.width,
      (await button.getAttribute('aria-label')) ?? undefined,
    ).toBeLessThanOrEqual(375);
  }
  await page.keyboard.press('Escape');
  await expect(details).toBeHidden();

  // A set.
  await page.getByRole('navigation').getByRole('button', { name: /^Sets/ }).click();
  await page.getByRole('button', { name: 'New set' }).click();
  await page.getByRole('dialog').getByLabel('Name').fill('Uroczystość Najświętszego Ciała i Krwi');
  await page.getByRole('dialog').getByRole('button', { name: 'Save set' }).click();
  await expect(page.getByRole('button', { name: 'Add pieces' })).toBeVisible();
  await fitsWidth(page, 375);

  // Settings, in the ⋮ on a window this narrow.
  await page.getByRole('button', { name: 'More options' }).first().click();
  await page.getByRole('menuitem', { name: 'Settings' }).click();
  await expect(page.getByRole('heading', { name: 'Settings' }).first()).toBeVisible();
  await fitsWidth(page, 375);
});

test('the open sidebar lines its set names up with its section names (#184)', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await imported(page);
  await page
    .locator('input[type=file][accept*=".json"]')
    .setInputFiles('../../docs/store/demo-data.json');
  await page
    .getByRole('dialog', { name: 'Import 1 set?' })
    .getByRole('button', { name: 'Import' })
    .click();
  const nav = page.locator('nav.sidebar');
  const set = nav.locator('.set', { hasText: 'Christmas Midnight Mass' });
  await expect(set).toBeVisible();
  const section = nav
    .getByRole('button', { name: /^All scores/ })
    .locator('.label')
    .first();
  // The set's name is the button's text, so its left edge is where a range around that text starts.
  const textLeft = () =>
    set.evaluate((button) => {
      const range = document.createRange();
      range.selectNodeContents(button);
      return range.getBoundingClientRect().left;
    });
  const labelLeft = async () => (await section.boundingBox())?.x ?? 0;
  await expect.poll(async () => Math.round(await textLeft())).toBe(Math.round(await labelLeft()));
});

test("the welcome's source cards light up under the pointer, as the sidebar's rows do (#178)", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/');
  const card = page.getByRole('button', { name: /^Link/ }); // every browser has it; only Chrome and Edge open a folder
  const background = () => card.evaluate((element) => getComputedStyle(element).backgroundColor);
  const resting = await background();
  await card.hover();
  await expect.poll(background).not.toBe(resting);
});
