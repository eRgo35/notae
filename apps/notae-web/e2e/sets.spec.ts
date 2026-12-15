import { expect, test, type Page } from './fixtures';
import { readFileSync } from 'node:fs';
import { SAMPLES_PATH } from './samples';

async function imported(page: Page): Promise<void> {
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
  await expect(page.locator('.groups li')).toHaveCount(12);
}

const section = (page: Page, name: string) =>
  page.getByRole('navigation').getByRole('button', { name: new RegExp(`^${name}`) });

test('a set gets pieces and a note, and the scores a star and a note', async ({ page }) => {
  await imported(page);

  await section(page, 'Sets').click();
  await expect(page.getByText('No sets yet')).toBeVisible();
  await page.getByRole('button', { name: 'New set' }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('Name').fill('Advent');
  await dialog.getByRole('button', { name: 'Save set' }).click();
  await expect(dialog).toBeHidden();

  // A new set opens.
  await expect(page.getByRole('heading', { name: 'Advent' })).toBeVisible();
  await page.getByRole('button', { name: 'Add pieces' }).click();
  await dialog.getByRole('searchbox').fill('veni');
  await dialog.getByRole('button', { name: /^Add .*Veni Emmanuel to set$/ }).click();
  await expect(dialog.getByText('1 added at the end of the set')).toBeVisible();
  await dialog.getByRole('tab', { name: 'Text note' }).click();
  await dialog.getByLabel('Note').fill('Psalm from the board');
  await dialog.getByRole('button', { name: 'Add note' }).click();
  await expect(dialog).toBeHidden();
  await expect(page.getByText('Psalm from the board')).toBeVisible();
  await expect(page.getByRole('button', { name: /Veni Emmanuel/ })).toBeVisible();

  // The piece's set note, in its details.
  await page.getByRole('button', { name: /Veni Emmanuel/ }).click();
  const details = page.getByRole('region', { name: 'Score details' });
  await details.getByRole('button', { name: 'Add set note' }).click();
  await dialog.getByLabel('Note').fill('cantor only');
  await dialog.getByRole('button', { name: 'Save note' }).click();
  await expect(details.getByText('cantor only')).toBeVisible();
  await details.getByRole('button', { name: 'Add to favorites' }).click();
  await expect(details.getByRole('button', { name: 'Remove from favorites' })).toBeVisible();

  await section(page, 'Favorites').click();
  await expect(page.locator('.groups li')).toHaveCount(1);
  await page.reload();
  await expect(section(page, 'Favorites')).toContainText('1');
  await expect(section(page, 'Sets')).toContainText('1');
});

test('an opened score is in Recent', async ({ page }) => {
  await imported(page);
  await expect(section(page, 'Recent')).toContainText('0');
  await page.getByRole('button', { name: /Gaudete/ }).click();
  await page.getByRole('button', { name: 'Open score' }).click();
  await expect(page.locator('canvas').first()).toBeVisible();
  await page.getByRole('button', { name: 'Back', exact: true }).click();
  await page.getByRole('button', { name: 'Back to library' }).click();
  await section(page, 'Recent').click();
  await expect(page.locator('.groups li')).toHaveCount(1);
  await expect(page.locator('.groups li')).toContainText('Gaudete');
});

test('sets and favourites go out in the export file and come back in', async ({ page }) => {
  await imported(page);
  await section(page, 'Sets').click();
  await page.getByRole('button', { name: 'New set' }).click();
  await page.getByRole('dialog').getByLabel('Name').fill('Lent');
  await page.getByRole('dialog').getByRole('button', { name: 'Save set' }).click();
  await section(page, 'All').click();
  await page.getByRole('button', { name: /Gaudete/ }).click();
  await page.getByRole('button', { name: 'Add to favorites' }).click();
  await page.keyboard.press('Escape');

  await page.getByRole('button', { name: 'Settings' }).click();
  await expect(page.getByRole('heading', { name: 'Settings' })).toBeVisible();
  const downloaded = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Export sets' }).click();
  const file = await downloaded;
  expect(file.suggestedFilename()).toMatch(/\.json$/);
  const path = test.info().outputPath('export.json');
  await file.saveAs(path);
  await expect(page.getByText('Favorites and sets exported')).toBeVisible();

  // Gone, then back from the file.
  await page.getByRole('button', { name: 'Back' }).click();
  await expect(page.locator('main.viewer')).toBeHidden();
  await section(page, 'Sets').click();
  await page.getByRole('button', { name: 'More actions for Lent' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Delete set' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Delete' }).click();
  await expect(page.getByText('No sets yet')).toBeVisible();

  await page.getByRole('button', { name: 'Settings' }).click();
  // The picker opens in the click itself: Safari opens none after a round trip to the Worker.
  await page.evaluate(() => {
    const click = HTMLInputElement.prototype.click;
    HTMLInputElement.prototype.click = function (this: HTMLInputElement) {
      document.body.dataset.pickedIn = window.event?.type ?? 'nothing';
      click.call(this);
    };
  });
  const chooser = page.waitForEvent('filechooser');
  await page.getByRole('button', { name: 'Import sets' }).click();
  await expect(page.locator('body')).toHaveAttribute('data-picked-in', 'click');
  await (
    await chooser
  ).setFiles({
    name: 'export.json',
    mimeType: 'application/json',
    buffer: readFileSync(path),
  });
  const confirm = page.getByRole('dialog');
  await expect(confirm.getByRole('heading', { name: 'Import 1 set?' })).toBeVisible();
  await confirm.getByRole('button', { name: 'Import' }).click();
  await expect(page.getByText('Favorites and sets imported')).toBeVisible();
  await page.getByRole('button', { name: 'Back' }).click();
  await expect(section(page, 'Sets')).toContainText('1');
  await expect(section(page, 'Favorites')).toContainText('1');
});

test('a set without a way to share files is downloaded as a .notae-set file', async ({ page }) => {
  await page.addInitScript(() => {
    // As a desktop browser without file sharing.
    Object.defineProperty(navigator, 'canShare', { value: undefined });
  });
  await imported(page);
  await page.getByRole('button', { name: /Gaudete/ }).click();
  await page.getByRole('button', { name: 'Add to set…' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'New set' }).click();
  await page.getByRole('dialog').getByLabel('Name').fill('Christmas');
  await page.getByRole('dialog').getByRole('button', { name: 'Save set' }).click();
  await page.keyboard.press('Escape');
  await section(page, 'Sets').click();
  await page
    .getByRole('button', { name: /Christmas/ })
    .first()
    .click();
  await expect(page.locator('.groups li, ul li')).toContainText(['Gaudete']);

  await page.getByRole('button', { name: 'Share' }).click();
  const downloaded = page.waitForEvent('download');
  await page.getByRole('dialog').getByRole('button', { name: 'Share set', exact: true }).click();
  expect((await downloaded).suggestedFilename()).toBe('Christmas.notae-set');
});

/** Opens Gaudete as the piece of a new set. */
async function openInSet(page: Page): Promise<void> {
  await imported(page);
  await page.getByRole('button', { name: /Gaudete/ }).click();
  await page.getByRole('button', { name: 'Add to set…' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'New set' }).click();
  await page.getByRole('dialog').getByLabel('Name').fill('Easter');
  await page.getByRole('dialog').getByRole('button', { name: 'Save set' }).click();
  await page.keyboard.press('Escape');
  await section(page, 'Sets').click();
  await page
    .getByRole('button', { name: /Easter/ })
    .first()
    .click();
  await page.getByRole('button', { name: /Gaudete/ }).click();
  await page.getByRole('button', { name: 'Open score' }).click();
}

/**
 * Waits until the core has the drawings the viewer sent: a save is a message to the Worker, which a reload in the
 * very instant a line ends can outrun.
 */
async function saved(page: Page): Promise<void> {
  await expect(page.locator('main.viewer')).not.toHaveAttribute('data-saving');
}

/** Draws one line on the first page. */
async function drawLine(page: Page): Promise<void> {
  await page.getByRole('button', { name: 'Draw', exact: true }).click();
  await stroke(page);
}

/** In drawing mode, one line on the first page. */
async function stroke(page: Page): Promise<void> {
  const layer = page.locator('svg.layer').first();
  const box = (await layer.boundingBox())!;
  await page.mouse.move(box.x + box.width * 0.2, box.y + box.height * 0.2);
  await page.mouse.down();
  await page.mouse.move(box.x + box.width * 0.5, box.y + box.height * 0.4, { steps: 5 });
  await page.mouse.up();
}

test('a drawing on a set piece is kept', async ({ page }) => {
  await openInSet(page);
  await drawLine(page);
  await page.getByRole('button', { name: 'Done' }).click();
  await expect(page.locator('svg.layer polyline')).toHaveCount(1);
  await saved(page);

  await page.reload();
  await page.getByRole('button', { name: /Gaudete/ }).click();
  await page.getByRole('button', { name: 'Open score' }).click();
  await expect(page.locator('svg.layer polyline')).toHaveCount(1);
  await expect(page.getByRole('button', { name: 'Hide drawings' })).toBeVisible();
});

test('a drawing is kept when the page reloads in drawing mode', async ({ page }) => {
  await openInSet(page);
  await drawLine(page);
  await expect(page.locator('svg.layer polyline')).toHaveCount(1);

  await saved(page);
  await page.reload();
  await page.getByRole('button', { name: /Gaudete/ }).click();
  await page.getByRole('button', { name: 'Open score' }).click();
  await expect(page.locator('svg.layer polyline')).toHaveCount(1);
});

/** Back from the viewer to the set, then Gaudete from All scores. */
async function openFromLibrary(page: Page): Promise<void> {
  await page.getByRole('button', { name: 'Back' }).click();
  await expect(page.locator('main.viewer')).toBeHidden();
  await section(page, 'All').click();
  await expect(page.getByRole('heading', { name: 'All scores' })).toBeVisible();
  await page.getByRole('button', { name: /Gaudete/ }).click();
  await expect(page.getByRole('region', { name: 'Score details' })).toBeVisible();
  await page.getByRole('button', { name: 'Open score' }).click();
}

test('a mark made in a set is on the score; In this set only keeps the set its own', async ({
  page,
}) => {
  await openInSet(page);
  await drawLine(page);
  await page.getByRole('button', { name: 'Done' }).click();
  await saved(page);

  // Opened from the library, the score shows it, and more can be drawn on it there.
  await openFromLibrary(page);
  await expect(page.locator('svg.layer polyline')).toHaveCount(1);
  await expect(page.getByRole('switch', { name: 'In this set only' })).toHaveCount(0);
  await drawLine(page);
  await expect(page.locator('svg.layer polyline')).toHaveCount(2);
  await expect(page.getByRole('switch', { name: 'In this set only' })).toHaveCount(0);
  await page.getByRole('button', { name: 'Done' }).click();
  await saved(page);

  // In the set, In this set only takes a copy; a line drawn then stays in the set.
  await page.getByRole('button', { name: 'Back' }).click();
  await expect(page.locator('main.viewer')).toBeHidden();
  await section(page, 'Sets').click();
  await page
    .getByRole('button', { name: /Easter/ })
    .first()
    .click();
  await page.getByRole('button', { name: /Gaudete/ }).click();
  await page.getByRole('button', { name: 'Open score' }).click();
  await expect(page.locator('svg.layer polyline')).toHaveCount(2);
  await page.getByRole('button', { name: 'Draw', exact: true }).click();
  await page.getByRole('switch', { name: 'In this set only' }).check();
  await stroke(page);
  await expect(page.locator('svg.layer polyline')).toHaveCount(3);
  await page.getByRole('button', { name: 'Done' }).click();
  await saved(page);
  await openFromLibrary(page);
  await expect(page.locator('svg.layer polyline')).toHaveCount(2);
});

test('a set is reordered by dragging a row by its handle, and the order is kept', async ({
  page,
}) => {
  await imported(page);
  await section(page, 'Sets').click();
  await page.getByRole('button', { name: 'New set' }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('Name').fill('Order');
  await dialog.getByRole('button', { name: 'Save set' }).click();
  await expect(dialog).toBeHidden();
  for (const text of ['One', 'Two', 'Three']) {
    await page.getByRole('button', { name: /^Add/ }).first().click();
    await dialog.getByRole('tab', { name: 'Text note' }).click();
    await dialog.getByLabel('Note').fill(text);
    await dialog.getByRole('button', { name: 'Add note' }).click();
    await expect(dialog).toBeHidden();
  }

  await page.getByRole('button', { name: 'Reorder' }).click();
  const labels = page.locator('ol.reorder .label');
  await expect(labels).toHaveText(['One', 'Two', 'Three']);
  const handle = page.getByRole('button', { name: 'Drag to reorder One' });
  const box = (await handle.boundingBox())!;
  const row = (await page.locator('ol.reorder li').first().boundingBox())!;
  const x = box.x + box.width / 2;
  const y = box.y + box.height / 2;
  await page.mouse.move(x, y);
  await page.mouse.down();
  await page.mouse.move(x, y + row.height, { steps: 4 });
  await page.mouse.move(x, y + row.height * 2, { steps: 4 });
  await page.mouse.up();
  await expect(labels).toHaveText(['Two', 'Three', 'One']);

  await page.getByRole('button', { name: 'Done' }).click();
  await page.reload();
  await section(page, 'Sets').click();
  await page.getByRole('button', { name: /Order/ }).first().click();
  await expect(page.locator('ul li')).toContainText(['Two', 'Three', 'One']);
});
