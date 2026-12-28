// Notes on bars in Line by line (#215): written with Note and a tap on a bar, shown as a numbered marker, listed in
// Notes, edited and deleted. e2e/lines.bars.json is a bar map for the five lines of e2e/lines.pdf.
import { expect, test } from './fixtures';
import { readFileSync, writeFileSync } from 'node:fs';
import { sha256 } from '../src/worker/library';
import { makeZip } from '../src/worker/zip-test-helpers';
import { withLibraryData } from './samples';

const WIDTHS = [60, 75, 90, 110, 165, 270];

test('a note on a bar: written, marked, listed, edited and deleted', async ({ page }) => {
  // Any PDF stands for the score: it opens line by line.
  const data = readFileSync('e2e/lines.pdf');
  const entry = { notation: { modern: 'a', widths: WIDTHS, bars: true } };
  const folder = `.notae/notation/${await sha256(data)}`;
  const zip = test.info().outputPath('bars.ntz');
  writeFileSync(
    zip,
    await makeZip([
      ...(await withLibraryData([{ name: 'Old Hundredth.pdf', data, entry }])),
      ...WIDTHS.flatMap((width) => [
        { name: `${folder}/modern-${width}.pdf`, data },
        { name: `${folder}/modern-${width}.bars.json`, data: readFileSync('e2e/lines.bars.json') },
      ]),
    ]),
  );
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(zip);
  await expect(page.getByRole('listitem')).toHaveCount(1);
  await page.getByRole('button', { name: 'Settings' }).click();
  await page.getByRole('button', { name: /^Opening scores/ }).click();
  await page.getByRole('radio', { name: 'Line by line' }).click();
  await page.getByRole('button', { name: 'Back to library' }).click();
  await page
    .getByRole('listitem')
    .first()
    .getByRole('button', { name: /^More actions/ })
    .click();
  await page.getByRole('button', { name: 'Open score' }).click();
  await expect(page.getByRole('img', { name: 'Line 5 of 5' })).toBeAttached();

  // Note, then a click on the right of the fourth line: bar 10.
  await page.getByRole('button', { name: 'Note', exact: true }).click();
  const line4 = page.getByRole('img', { name: 'Line 4 of 5' });
  const box = (await line4.boundingBox())!;
  await line4.click({ position: { x: box.width * 0.85, y: box.height / 2 } });
  const sheet = page.getByRole('dialog', { name: 'Note on bar 10' });
  await expect(sheet).toBeVisible();
  await sheet.getByRole('textbox').fill('breathe here');
  await sheet.getByRole('button', { name: 'Save note' }).click();
  await expect(sheet).toBeHidden();

  // Its marker, numbered, over bar 10.
  const marker = page.getByRole('button', { name: 'Note 1, bar 10' });
  await expect(marker).toHaveText('1');
  const mark = (await marker.boundingBox())!;
  expect(mark.x + mark.width / 2).toBeCloseTo(box.x + box.width * 0.84, -1);

  // The list beside the lines; a note in it brings its line to the top.
  const lines = page.locator('.lines');
  await page.setViewportSize({ width: 1280, height: 260 });
  await lines.evaluate((column) => (column.scrollTop = 0));
  await page.getByRole('button', { name: 'Notes · 1' }).click();
  const pane = page.getByRole('complementary', { name: 'Notes on bars' });
  await pane.getByRole('button', { name: /Bar 10/ }).click();
  await expect
    .poll(() =>
      lines.evaluate(
        (column) => column.scrollTop - column.querySelectorAll<HTMLElement>('.line')[3]!.offsetTop,
      ),
    )
    .toBe(0);
  await page.keyboard.press('Escape');
  await expect(pane).toBeHidden();
  await page.setViewportSize({ width: 1280, height: 720 });

  // Edit from the marker.
  await marker.click();
  const popup = page.getByRole('dialog', { name: 'Bar 10' });
  await expect(popup).toContainText('breathe here');
  await popup.getByRole('button', { name: 'Edit note' }).click();
  const editor = page.getByRole('dialog', { name: 'Note on bar 10' });
  await expect(editor.getByRole('textbox')).toHaveValue('breathe here');
  await editor.getByRole('textbox').fill('breathe later');
  await editor.getByRole('button', { name: 'Save note' }).click();
  await marker.click();
  await expect(popup).toContainText('breathe later');

  // Delete it: the marker goes, and the count with it.
  await popup.getByRole('button', { name: 'Delete' }).click();
  await expect(marker).toBeHidden();
  await expect(page.getByRole('button', { name: 'Notes · 0' })).toBeVisible();
});
