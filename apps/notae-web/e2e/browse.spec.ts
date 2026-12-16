import { expect, test, type Page } from './fixtures';
import { readFileSync, writeFileSync } from 'node:fs';
import { makeZip } from '../src/worker/zip-test-helpers';
import { SAMPLES_PATH, withLibraryData } from './samples';

/** Picks the library's [layout] (Compact, Normal or Relaxed) with the filter row's layout button. */
async function chooseLayout(page: Page, layout: string): Promise<void> {
  await page.getByRole('button', { name: /^Layout, / }).click();
  await page.getByRole('radio', { name: layout }).check();
  await expect(page.getByRole('button', { name: `Layout, ${layout}` })).toBeVisible();
}

test('search finds a score by title and back returns to the library', async ({ page }) => {
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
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
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
  await chooseLayout(page, 'Compact');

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
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
  await expect(page.getByRole('listitem')).toHaveCount(12);
  await page.getByRole('button', { name: 'Library', exact: true }).click();
  await expect(page.getByRole('dialog')).toBeVisible();

  await page.goBack();
  await expect(page.getByRole('dialog')).toBeHidden();
  await expect(page.getByRole('listitem')).toHaveCount(12);
  await expect(page.getByRole('button', { name: 'Search' })).toBeVisible();
});

test('sections have headings in the library, not in Search, and details close to their score', async ({
  page,
}, info) => {
  await page.setViewportSize({ width: 375, height: 740 });
  const scores = [
    { number: 7, title: 'Kyrie' },
    { number: 310, title: 'Gloria' },
    { number: 320, title: 'Sanctus' },
    { number: 405, title: 'Gloria in excelsis' },
  ].map((entry) => ({
    name: `${entry.title}.pdf`,
    data: new TextEncoder().encode(`%PDF-1.4 ${entry.title}`),
    entry,
  }));
  const layout = {
    sections: [
      { from: 300, to: 399, name: 'Boże Narodzenie' },
      { from: 400, to: 499, name: 'Wielkanoc' },
    ],
  };
  const ntz = info.outputPath('schola.ntz');
  writeFileSync(ntz, await makeZip(await withLibraryData(scores, layout)));
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(ntz);
  const headings = page.getByRole('heading', { level: 2 });
  for (const layout of ['Compact', 'Relaxed', 'Normal']) {
    await expect(headings).toHaveText(['Boże Narodzenie', 'Wielkanoc', 'Other']);
    await expect(page.getByRole('listitem')).toHaveCount(4);
    await chooseLayout(page, layout);
  }

  // Next goes over the heading to the next section's score, and the keyboard comes back to it.
  await page.getByRole('button', { name: 'Sanctus' }).click();
  const details = page.getByRole('region', { name: 'Score details' });
  await details.getByRole('button', { name: 'Next score' }).click();
  await expect(details.getByRole('heading', { name: 'Gloria in excelsis' })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(page.getByRole('listitem').nth(2).getByRole('button')).toBeFocused();

  await page.keyboard.press('ControlOrMeta+k');
  await page.getByRole('searchbox').fill('gloria');
  await expect(page.getByRole('listitem')).toHaveCount(2);
  await expect(headings).toHaveCount(0);
});

for (const [width, height] of [
  [1440, 900],
  [1280, 800],
] as const) {
  test(`the wide library at ${width}×${height}: / searches, a tap shows the pane, Escape closes it`, async ({
    page,
  }, info) => {
    await page.setViewportSize({ width, height });
    const zip = info.outputPath('lines.zip');
    const fake = (title: string) => ({
      name: `${title}.pdf`,
      data: new TextEncoder().encode(`%PDF-1.4 ${title}`),
    });
    writeFileSync(
      zip,
      await makeZip([
        { name: 'Lines.pdf', data: readFileSync('e2e/lines.pdf') },
        fake('Kyrie'),
        fake('Sanctus'),
      ]),
    );
    await page.goto('/');
    await page.locator('input[type=file][accept*=".zip"]').setInputFiles(zip);
    const items = page.getByRole('listitem');
    await expect(items).toHaveCount(3);

    // slash_focuses_search: / opens the one search with the keyboard in its field; in the field it is typed.
    await page.keyboard.press('/');
    const field = page.getByRole('searchbox');
    await expect(field).toBeFocused();
    await page.keyboard.type('ky/');
    await expect(field).toHaveValue('ky/');
    await page.keyboard.press('Escape');
    await expect(field).toBeHidden();
    await expect(items).toHaveCount(3);

    // click_shows_details_pane: the details come beside the scores, which stay in reach.
    const lines = page.locator('[data-selection-id]').filter({ hasText: 'Lines' });
    await lines.click();
    const details = page.getByRole('region', { name: 'Score details' });
    await expect(details.getByRole('heading', { name: 'Lines' })).toBeVisible();
    const pane = page.locator('aside.pane');
    await expect
      .poll(
        async () =>
          Math.round((await pane.boundingBox())?.x ?? 0) +
          Math.round((await pane.boundingBox())?.width ?? 0),
      )
      .toBe(width);
    await expect(page.locator('main.list')).not.toHaveAttribute('inert');
    // The first page pages through the score.
    await expect(details.getByText('Page 1 of 5')).toBeVisible();
    await details.getByRole('button', { name: 'Next page' }).click();
    await expect(details.getByText('Page 2 of 5')).toBeVisible();
    await expect(details.locator('canvas')).toBeVisible();

    // escape_closes_pane_and_returns_focus
    await page.keyboard.press('Escape');
    await expect(details).toBeHidden();
    await expect(lines).toBeFocused();

    // The sidebar folds into the rail and back.
    await page.getByRole('button', { name: 'Hide sidebar' }).click();
    await expect(page.locator('nav.sidebar.rail')).toBeVisible();
    await page.getByRole('button', { name: 'Show sidebar' }).click();
    await expect(page.locator('nav.sidebar:not(.rail)')).toBeVisible();
  });
}
