import { expect, test, tourSkipped } from './fixtures';
import { writeFileSync } from 'node:fs';
import { makeZip } from '../src/worker/zip-test-helpers';
import { NO_LIBRARY_DATA, SAMPLES, SAMPLES_PATH, withLibraryData, withoutLast } from './samples';

test('a ZIP file becomes the library and survives a reload', async ({ page }) => {
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
  await expect(page.getByRole('listitem')).toHaveCount(12);
  await page.reload();
  await expect(page.getByRole('listitem')).toHaveCount(12);
});

test('the Welcome screen offers a link, a ZIP or .ntz file, and a folder only where the browser can open one', async ({
  page,
}) => {
  await page.goto('/');
  await expect(page.getByRole('heading', { name: 'Welcome to Notæ' })).toBeVisible();
  await expect(page.getByRole('button', { name: /^Link/ })).toBeVisible();
  await expect(page.getByRole('button', { name: /^ZIP file/ })).toBeVisible();
  await expect(page.getByRole('button', { name: /^Restore a backup.*\.ntz/ })).toBeVisible();
  const picker = await page.evaluate(() => 'showDirectoryPicker' in window);
  await expect(page.getByRole('button', { name: /^Folder on this computer/ })).toHaveCount(
    picker ? 1 : 0,
  );
});

test('a text file is refused with the Android message', async ({ page }) => {
  await page.goto('/');
  await page
    .locator('input[type=file][accept*=".zip"]')
    .setInputFiles('../../docs/store/README.md');
  await expect(page.getByText('This file is not a ZIP.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Close' })).toBeFocused();
  await page.getByRole('button', { name: 'Close' }).click();
  // Gone once its copy has faded out (closeDialog()).
  await expect(page.getByText('This file is not a ZIP.')).toHaveCount(0);
  await expect(page.getByRole('button', { name: /^ZIP file/ })).toBeVisible();
});

test('a failed import offers another file', async ({ page }) => {
  await page.goto('/');
  await page
    .locator('input[type=file][accept*=".zip"]')
    .setInputFiles('../../docs/store/README.md');
  const chooser = page.waitForEvent('filechooser');
  await page.getByRole('button', { name: 'Choose another' }).click();
  await (await chooser).setFiles(SAMPLES_PATH);
  await expect(page.getByRole('listitem')).toHaveCount(12);
});

test('a ZIP replaces an open library only once the user says so', async ({ page }, info) => {
  const nine = info.outputPath('nine.zip');
  writeFileSync(nine, withoutLast(SAMPLES, 3));
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
  await expect(page.getByRole('listitem')).toHaveCount(12);

  for (const answer of ['Cancel', 'Replace']) {
    await page.getByRole('button', { name: 'Library' }).click();
    const chooser = page.waitForEvent('filechooser');
    await page.getByRole('button', { name: 'Choose ZIP file' }).click();
    await (await chooser).setFiles(nine);
    await expect(
      page.getByText('Replace your library with the scores in “nine.zip”?'),
    ).toBeVisible();
    await page.getByRole('button', { name: answer }).click();
  }
  await expect(page.getByRole('listitem')).toHaveCount(9);
  await page.reload();
  await expect(page.getByRole('listitem')).toHaveCount(9);
});

test('a ZIP chosen from a score opened from Search asks before it replaces', async ({
  page,
}, info) => {
  const nine = info.outputPath('nine.zip');
  writeFileSync(nine, withoutLast(SAMPLES, 3));
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
  await expect(page.getByRole('listitem')).toHaveCount(12);
  await tourSkipped(page);
  await page.keyboard.press('ControlOrMeta+k');
  await page.getByRole('searchbox').fill('silent');
  await page.getByRole('button', { name: 'Silent Night' }).click();
  await page.getByRole('button', { name: 'Open score' }).click();
  await expect(page.getByRole('img', { name: 'Page 1 of 1' })).toBeVisible();
  await page.getByRole('button', { name: 'Library', exact: true }).click();
  const chooser = page.waitForEvent('filechooser');
  await page.getByRole('button', { name: 'Choose ZIP file' }).click();
  await (await chooser).setFiles(nine);
  await expect(page.getByText('Replace your library with the scores in “nine.zip”?')).toBeVisible();
  await page.getByRole('button', { name: 'Cancel' }).click();
  await page.getByRole('button', { name: 'Back' }).click(); // the score
  await expect(page.getByRole('listitem')).toHaveCount(1);
});

test('an .ntz without library data says so, and its scores open', async ({ page }, info) => {
  const ntz = info.outputPath('schola.ntz');
  writeFileSync(ntz, SAMPLES);
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(ntz);
  await expect(page.getByText(NO_LIBRARY_DATA)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Close' })).toBeFocused();
  await page.getByRole('button', { name: 'Close' }).click();
  // Gone once its copy has faded out (closeDialog()).
  await expect(page.getByText(NO_LIBRARY_DATA)).toHaveCount(0);
  await expect(page.getByRole('listitem')).toHaveCount(12);
});

test('a package with problems says so in the banner, and its scores open', async ({
  page,
}, info) => {
  const ntz = info.outputPath('schola.ntz');
  const pdf = (name: string) => ({ name, data: new TextEncoder().encode(`%PDF-1.4 ${name}`) });
  const scores = [pdf('1 - Ave.pdf'), { ...pdf('2 - Kyrie.pdf'), entry: { size: 1 } }];
  writeFileSync(ntz, await makeZip(await withLibraryData(scores)));
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(ntz);
  await expect(page.getByText('This package has 1 problem. Its scores still open.')).toBeVisible();
  await expect(page.getByText(NO_LIBRARY_DATA)).toBeHidden();
  await expect(page.getByRole('listitem')).toHaveCount(2);
});

test('a folder without PDFs, or one the browser cannot open, says so about the folder', async ({
  page,
  browserName,
}) => {
  test.skip(browserName !== 'chromium', 'only Chromium opens folders');
  await page.goto('/');
  // An empty folder in the origin's private storage stands in for the one the user would pick.
  await page.evaluate(async () => {
    const root = await navigator.storage.getDirectory();
    const empty = await root.getDirectoryHandle('empty-folder', { create: true });
    (window as unknown as { showDirectoryPicker: () => Promise<unknown> }).showDirectoryPicker =
      async () => empty;
  });
  await page.getByRole('button', { name: /^Folder on this computer/ }).click();
  await expect(page.getByText('There are no PDFs in this folder.')).toBeVisible();
  await page.getByRole('button', { name: 'Close' }).click();

  await page.evaluate(() => {
    (window as unknown as { showDirectoryPicker: () => Promise<unknown> }).showDirectoryPicker =
      async () => {
        throw new DOMException('refused', 'SecurityError');
      };
  });
  await page.getByRole('button', { name: /^Folder on this computer/ }).click();
  await expect(page.getByText(/^The folder could not be read: /)).toBeVisible();
});

test('the prepared samples package shows its composers (#183)', async ({ page }) => {
  await page.goto('/');
  await page
    .locator('input[type=file][accept*=".zip"]')
    .setInputFiles('../../docs/store/notae-samples.ntz');
  await expect(page.getByRole('listitem').filter({ hasText: 'Silent Night' })).toContainText(
    'Franz Xaver Gruber',
  );
});
