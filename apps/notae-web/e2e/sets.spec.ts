import { expect, test, type Page } from './fixtures';
import { readFileSync } from 'node:fs';
import { SAMPLES_PATH } from './samples';

async function imported(page: Page): Promise<void> {
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
  // The scan's end, not its first "0 scores": on a busy machine it takes more than expect's 5 s (#167).
  await expect(page.getByRole('status').filter({ hasText: /^Finished:/ })).toBeVisible({
    timeout: 30_000,
  });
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
  await expect(page.getByRole('button', { name: /Veni Emmanuel/ }).first()).toBeVisible();

  // The piece's set note, in its details.
  await page
    .getByRole('button', { name: /^More actions for Veni Emmanuel/ })
    .first()
    .click();
  const details = page.getByRole('region', { name: 'Score details' });
  await details.getByRole('button', { name: 'Add set note' }).click();
  await dialog.getByLabel('Note').fill('cantor only');
  await dialog.getByRole('button', { name: 'Save note' }).click();
  await expect(details.getByText('cantor only')).toBeVisible();
  await details.getByRole('button', { name: 'Add to favorites' }).click();
  await expect(details.getByRole('button', { name: 'Remove from favorites' })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(details).toBeHidden();

  await section(page, 'Favorites').click();
  await expect(page.locator('.groups li')).toHaveCount(1);
  await page.reload();
  await expect(section(page, 'Favorites')).toContainText('1');
  await expect(section(page, 'Sets')).toContainText('1');
});

test('an opened score is in Recent', async ({ page }) => {
  await imported(page);
  await expect(section(page, 'Recent')).toContainText('0');
  await page.locator('[data-selection-id]', { hasText: 'Gaudete' }).click();
  await expect(page.locator('canvas').first()).toBeVisible();
  await page.getByRole('button', { name: 'Back', exact: true }).click();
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
  await page.getByRole('button', { name: /^More actions for Gaudete/ }).click();
  await page.getByRole('button', { name: 'Add to favorites' }).click();
  await page.keyboard.press('Escape');

  await page.getByRole('button', { name: 'Settings' }).click();
  await expect(page.getByRole('heading', { name: 'Settings' })).toBeVisible();
  await page.getByRole('button', { name: /^Backup/ }).click();
  const downloaded = page.waitForEvent('download');
  await page.getByRole('button', { name: /^Export sets and favorites/ }).click();
  const file = await downloaded;
  expect(file.suggestedFilename()).toMatch(/\.json$/);
  const path = test.info().outputPath('export.json');
  await file.saveAs(path);
  await expect(page.getByText(/^Save to a file · last export /)).toBeVisible();

  // Gone, then back from the file.
  await page.getByRole('button', { name: 'Back to library' }).click();
  await expect(page.locator('main.viewer')).toBeHidden();
  await section(page, 'Sets').click();
  await page.getByRole('button', { name: 'More actions for Lent' }).click();
  await page.getByRole('menuitem', { name: 'Delete set' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Delete' }).click();
  await expect(page.getByText('No sets yet')).toBeVisible();

  await page.getByRole('button', { name: 'Settings' }).click();
  await page.getByRole('button', { name: /^Backup/ }).click();
  // The picker opens in the click itself: Safari opens none after a round trip to the Worker.
  await page.evaluate(() => {
    const click = HTMLInputElement.prototype.click;
    HTMLInputElement.prototype.click = function (this: HTMLInputElement) {
      document.body.dataset.pickedIn = window.event?.type ?? 'nothing';
      click.call(this);
    };
  });
  const chooser = page.waitForEvent('filechooser');
  await page.getByRole('button', { name: /^Import sets and favorites/ }).click();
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
  await expect(page.getByText('Sets and favorites imported')).toBeVisible();
  await page.getByRole('button', { name: 'Back to library' }).click();
  await expect(section(page, 'Sets')).toContainText('1');
  await expect(section(page, 'Favorites')).toContainText('1');
});

test('a set without a way to share files is downloaded as a .notae-set file', async ({ page }) => {
  await page.addInitScript(() => {
    // As a desktop browser without file sharing.
    Object.defineProperty(navigator, 'canShare', { value: undefined });
  });
  await imported(page);
  await page.getByRole('button', { name: /^More actions for Gaudete/ }).click();
  await page.getByRole('button', { name: 'Add to set…' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'New set' }).click();
  await page.getByRole('dialog').getByLabel('Name').fill('Christmas');
  await page.getByRole('dialog').getByRole('button', { name: 'Save set' }).click();
  await expect(page.getByRole('dialog')).toBeHidden();
  await page.keyboard.press('Escape');
  await section(page, 'Sets').click();
  await page
    .getByRole('button', { name: /Christmas/ })
    .first()
    .click();
  await expect(page.locator('ol.grid li')).toContainText(['Gaudete']);

  await page.getByRole('button', { name: 'Share' }).click();
  const downloaded = page.waitForEvent('download');
  await page.getByRole('dialog').getByRole('button', { name: 'Share set', exact: true }).click();
  expect((await downloaded).suggestedFilename()).toBe('Christmas.notae-set');
});

/** Opens Gaudete as the piece of a new set. */
async function openInSet(page: Page): Promise<void> {
  await imported(page);
  await page.getByRole('button', { name: /^More actions for Gaudete/ }).click();
  await page.getByRole('button', { name: 'Add to set…' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'New set' }).click();
  await page.getByRole('dialog').getByLabel('Name').fill('Easter');
  await page.getByRole('dialog').getByRole('button', { name: 'Save set' }).click();
  await expect(page.getByRole('dialog')).toBeHidden();
  await page.keyboard.press('Escape');
  await section(page, 'Sets').click();
  await page
    .getByRole('button', { name: /Easter/ })
    .first()
    .click();
  // The set's own rows: until the core's snapshot opens it, the list shown before is still there to click.
  await expect(page.getByRole('heading', { name: 'Easter' })).toBeVisible();
  await page.locator('[data-selection-id]', { hasText: 'Gaudete' }).click();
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
  await page.locator('[data-selection-id]', { hasText: 'Gaudete' }).click();
  await expect(page.locator('svg.layer polyline')).toHaveCount(1);
  await expect(page.getByRole('button', { name: 'Hide drawings' })).toBeVisible();
});

test('a drawing is kept when the page reloads in drawing mode', async ({ page }) => {
  await openInSet(page);
  await drawLine(page);
  await expect(page.locator('svg.layer polyline')).toHaveCount(1);

  await saved(page);
  await page.reload();
  await page.locator('[data-selection-id]', { hasText: 'Gaudete' }).click();
  await expect(page.locator('svg.layer polyline')).toHaveCount(1);
});

/** Back from the viewer to the set, then Gaudete from All scores. */
async function openFromLibrary(page: Page): Promise<void> {
  await page.getByRole('button', { name: 'Back' }).click();
  await expect(page.locator('main.viewer')).toBeHidden();
  await section(page, 'All').click();
  await expect(page.getByRole('heading', { name: 'All scores' })).toBeVisible();
  await page.locator('[data-selection-id]', { hasText: 'Gaudete' }).click();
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
  // The set's own rows: until the core's snapshot opens it, the list shown before is still there to click.
  await expect(page.getByRole('heading', { name: 'Easter' })).toBeVisible();
  // The row, not its drag handle (B5).
  await page.locator('[data-selection-id]', { hasText: 'Gaudete' }).click();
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

/** The set Order with the notes One, Two and Three, open. */
async function orderSet(page: Page): Promise<void> {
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
  await expect(page.locator('ol.grid li')).toHaveText(['One', 'Two', 'Three']);
  await screenSettled(page);
}

/** How far the tile with [text] is drawn off its place, by its transform, in whole pixels. */
const shifted = (page: Page, text: string) =>
  page
    .locator('ol.grid li')
    .filter({ hasText: text })
    .evaluate((tile) => {
      const { m41, m42 } = new DOMMatrix(getComputedStyle(tile).transform);
      return { x: m41, y: m42 };
    });

/** The middle of each tile. */
async function middles(page: Page): Promise<{ x: number; y: number }[]> {
  const boxes = await page
    .locator('ol.grid li')
    .evaluateAll((tiles) => tiles.map((tile) => tile.getBoundingClientRect().toJSON() as DOMRect));
  return boxes.map((box) => ({ x: box.x + box.width / 2, y: box.y + box.height / 2 }));
}

type Point = { x: number; y: number };

/** How far the tile with [text], laid out at [from], is drawn from [to]. */
async function offBy(page: Page, text: string, from: Point, to: Point): Promise<number> {
  const { x, y } = await shifted(page, text);
  return Math.hypot(from.x + x - to.x, from.y + y - to.y);
}

/**
 * Where [texts]' tiles are at each of the next [frames] frames, collected in the page. Counted in frames, not time: a
 * busy machine draws fewer frames in a given time (#195).
 */
async function filmPlaces(page: Page, texts: string[], frames: number): Promise<void> {
  await page.evaluate(
    ([texts, frames]) => {
      const film: number[][] = [];
      (window as unknown as { film: number[][] }).film = film;
      const frame = () => {
        const tiles = [...document.querySelectorAll('ol.grid li')];
        film.push(
          texts.flatMap((text) => {
            const box = tiles
              .find((tile) => tile.textContent?.trim() === text)!
              .getBoundingClientRect();
            return [box.left, box.top];
          }),
        );
        if (film.length < frames) requestAnimationFrame(frame);
      };
      requestAnimationFrame(frame);
    },
    [texts, frames] as const,
  );
}

test('a set is reordered by dragging a tile in its grid, and the order is kept', async ({
  page,
}) => {
  await orderSet(page);
  const [one, two, three] = await middles(page);
  await page.mouse.move(one!.x, one!.y);
  await page.mouse.down();
  await page.mouse.move(two!.x, two!.y, { steps: 4 });
  await page.mouse.move(three!.x, three!.y, { steps: 4 });
  await page.mouse.up();
  const tiles = page.locator('ol.grid li');
  await expect(tiles).toHaveText(['Two', 'Three', 'One']);
  // The click that ends the drag opened nothing.
  await expect(page.getByRole('dialog')).toBeHidden();

  // The keyboard moves the tile it is on, and stays on it.
  await page.getByRole('button', { name: 'One', exact: true }).focus();
  await page.keyboard.press('Control+ArrowLeft');
  await expect(tiles).toHaveText(['Two', 'One', 'Three']);
  await page.keyboard.press('Control+ArrowLeft');
  await expect(tiles).toHaveText(['One', 'Two', 'Three']);
  await page.keyboard.press('Control+ArrowRight');
  await expect(tiles).toHaveText(['Two', 'One', 'Three']);
  await expect(page.getByRole('button', { name: 'One', exact: true })).toBeFocused();

  await page.reload();
  await section(page, 'Sets').click();
  await page.getByRole('button', { name: /Order/ }).first().click();
  await expect(tiles).toHaveText(['Two', 'One', 'Three']);
});

test('the tiles a dragged tile passes glide out of its way, and nothing moves twice at the drop (#188)', async ({
  page,
}) => {
  await orderSet(page);
  const tiles = page.locator('ol.grid li');
  const [one, two, three] = await middles(page);
  await page.mouse.move(one!.x, one!.y);
  await page.mouse.down();

  // One over Two: Two glides (a transition on its transform, Medium) into One's place; Three stays.
  await page.mouse.move(two!.x, two!.y, { steps: 4 });
  const gliding = await tiles
    .filter({ hasText: 'Two' })
    .evaluate((tile) =>
      tile
        .getAnimations()
        .map((a) => [(a as CSSTransition).transitionProperty, a.effect?.getTiming().duration]),
    );
  expect(gliding).toContainEqual(['transform', 220]);
  await expect.poll(() => offBy(page, 'Two', two!, one!)).toBeLessThan(0.1);
  expect(await shifted(page, 'Three')).toEqual({ x: 0, y: 0 });

  // On over Three: it makes room too.
  await page.mouse.move(three!.x, three!.y, { steps: 4 });
  await expect.poll(() => offBy(page, 'Three', three!, two!)).toBeLessThan(0.1);
  const rest = await tiles.evaluateAll((all) =>
    all.slice(1).flatMap((tile) => {
      const box = tile.getBoundingClientRect();
      return [box.left, box.top];
    }),
  );

  // Dropped: the new order arrives and Two and Three are already where it puts them, at every frame.
  await filmPlaces(page, ['Two', 'Three'], 40);
  await page.mouse.up();
  await expect(tiles).toHaveText(['Two', 'Three', 'One']);
  await page.waitForFunction(() => (window as unknown as { film: number[][] }).film.length >= 40);
  const film = await page.evaluate(() => (window as unknown as { film: number[][] }).film);
  for (const places of film)
    places.forEach((place, i) => expect(Math.abs(place - rest[i]!)).toBeLessThan(1));
  expect(await shifted(page, 'Two')).toEqual({ x: 0, y: 0 });
});

test('with less motion the tiles make room at once', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await orderSet(page);
  const tiles = page.locator('ol.grid li');
  const [one, two] = await middles(page);
  await page.mouse.move(one!.x, one!.y);
  await page.mouse.down();
  await page.mouse.move(two!.x, two!.y, { steps: 4 });
  expect(
    await tiles.filter({ hasText: 'Two' }).evaluate((tile) => tile.getAnimations().length),
  ).toBe(0);
  expect(await offBy(page, 'Two', two!, one!)).toBeLessThan(0.1);
  await page.mouse.up();
  await expect(tiles).toHaveText(['Two', 'One', 'Three']);
});

/** Makes the set [name] from the Sets section, and comes back to the library's scores. */
async function newSet(page: Page, name: string): Promise<void> {
  await section(page, 'Sets').click();
  await page.getByRole('button', { name: 'New set' }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('Name').fill(name);
  await dialog.getByRole('button', { name: 'Save set' }).click();
  await expect(dialog).toBeHidden();
  await section(page, 'All').click();
  await expect(page.locator('.groups li')).toHaveCount(12);
  await screenSettled(page);
}

/**
 * Waits for a screen change to end (#214: the sections cross-fade, a set slides in): until then the page takes no
 * presses and its rows are not where they will be, so a drag or a long press by the mouse must wait for it.
 */
async function screenSettled(page: Page): Promise<void> {
  await expect
    .poll(() => page.evaluate(() => document.documentElement.dataset.screenChange ?? null))
    .toBeNull();
}

const tile = (page: Page, title: RegExp) =>
  page.locator('.groups li .row').filter({ hasText: title });

test('a long press picks scores, which go to a set together', async ({ page }) => {
  await imported(page);
  await newSet(page, 'Advent');

  // Held 500 ms: picking starts, and the click that ends the press does not show the details.
  const gaudete = tile(page, /Gaudete/);
  // hover() scrolls the tile into view and puts the mouse on it: WebKit's scrollIntoViewIfNeeded() left it below the
  // window, and the press went to the page.
  await gaudete.hover();
  await page.mouse.down();
  await page.waitForTimeout(650);
  await page.mouse.up();
  await expect(page.getByRole('heading', { name: '1 selected' })).toBeVisible();
  await expect(page.getByRole('region', { name: 'Score details' })).toHaveCount(0);
  const bar = page.getByRole('toolbar');
  await expect(bar).toBeVisible();

  // A tap picks another; Escape ends the picking, Ctrl-click starts it again.
  await tile(page, /Veni Emmanuel/).click();
  await expect(page.getByRole('heading', { name: '2 selected' })).toBeVisible();
  await expect(bar.getByRole('button', { name: 'Details' })).toBeDisabled();
  await page.keyboard.press('Escape');
  await expect(bar).toBeHidden();
  await gaudete.click({ modifiers: ['ControlOrMeta'] });
  await tile(page, /Veni Emmanuel/).click({ modifiers: ['ControlOrMeta'] });
  await expect(page.getByRole('heading', { name: '2 selected' })).toBeVisible();

  await bar.getByRole('button', { name: 'Add to set' }).click();
  await page
    .getByRole('dialog')
    .getByRole('button', { name: /Advent/ })
    .click();
  await expect(bar).toBeHidden();
  await section(page, 'Sets').click();
  await page
    .getByRole('button', { name: /Advent/ })
    .first()
    .click();
  await expect(page.locator('ol.grid li')).toHaveCount(2);
});

test('the picked scores are downloaded as PDFs where files cannot be shared', async ({ page }) => {
  await page.addInitScript(() => {
    Object.defineProperty(navigator, 'canShare', { value: undefined });
  });
  await imported(page);
  await tile(page, /Gaudete/).click({ modifiers: ['ControlOrMeta'] });
  const downloaded = page.waitForEvent('download');
  await page.getByRole('toolbar').getByRole('button', { name: 'Share' }).click();
  expect((await downloaded).suggestedFilename()).toMatch(/\.pdf$/);
});

test('sets are sorted from the ⋮, a set by its options, and Start opens its first piece', async ({
  page,
}) => {
  await imported(page);
  await newSet(page, 'Zeta');
  await newSet(page, 'Alpha');
  await section(page, 'Sets').click();
  const names = page.locator('.cards .name');
  await expect(names).toHaveText(['Alpha', 'Zeta']);
  const sortBy = async (name: string) => {
    await page.getByRole('button', { name: 'More options' }).click();
    await page.getByRole('menuitem', { name: 'Sort' }).click();
    await page.getByRole('menuitemradio', { name }).click();
  };
  await expect(page.getByRole('button', { name: /^Sort by, / })).toHaveCount(0);
  await sortBy('Name');
  await expect(names).toHaveText(['Alpha', 'Zeta']);
  await sortBy('Last edited');

  // Pieces added to Zeta in one go, then sorted by title.
  await section(page, 'All').click();
  for (const title of [/Veni Emmanuel/, /Gaudete/])
    await tile(page, title).click({ modifiers: ['ControlOrMeta'] });
  await page.getByRole('toolbar').getByRole('button', { name: 'Add to set' }).click();
  await page.getByRole('dialog').getByRole('button', { name: /Zeta/ }).click();
  await section(page, 'Sets').click();
  await page.getByRole('button', { name: /Zeta/ }).first().click();
  const rows = page.locator('ol.grid li');
  await expect(rows).toHaveCount(2);
  await page.getByRole('button', { name: 'More options' }).click();
  await page.getByRole('menuitem', { name: 'Sort by title' }).click();
  await expect(rows.first()).toContainText('Gaudete');

  await page.getByRole('button', { name: 'Start' }).click();
  await expect(page.locator('main.viewer')).toBeVisible();
  await expect(page.locator('canvas').first()).toBeVisible();
});

test('a piece is dragged by its tile, and stays closed', async ({ page }) => {
  await imported(page);
  await newSet(page, 'Drag');
  for (const title of [/Veni Emmanuel/, /Gaudete/])
    await tile(page, title).click({ modifiers: ['ControlOrMeta'] });
  await page.getByRole('toolbar').getByRole('button', { name: 'Add to set' }).click();
  await page.getByRole('dialog').getByRole('button', { name: /Drag/ }).click();
  await section(page, 'Sets').click();
  await page.getByRole('button', { name: /^Drag/ }).first().click();
  await expect(page.getByRole('heading', { name: 'Drag', level: 1 })).toBeVisible();
  await screenSettled(page);
  await expect(page.locator('ol.grid li')).toHaveCount(2);
  const tiles = page.locator('ol.grid li');
  await expect(tiles).toHaveCount(2);
  const firstTitle = (await tiles.first().locator('.title').textContent())!.trim();
  const [first, second] = await middles(page);
  await page.mouse.move(first!.x, first!.y);
  await page.mouse.down();
  await page.mouse.move(second!.x, second!.y, { steps: 6 });
  // It is numbered by where it would land.
  await expect(tiles.first().locator('.place')).toHaveText('2');
  await page.mouse.up();
  await expect(tiles.last()).toContainText(firstTitle);
  await expect(page.getByRole('heading', { name: 'Drag', level: 1 })).toBeVisible();
});

test('the keyboard alone starts picking from the details, and gets back to the score', async ({
  page,
}) => {
  await imported(page);
  const gaudete = tile(page, /Gaudete/);
  await page.getByRole('button', { name: /^More actions for Gaudete/ }).focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('region', { name: 'Score details' })).toBeVisible();
  // Tab to the details' Select.
  let onSelect = false;
  for (let i = 0; i < 40 && !onSelect; i++) {
    await page.keyboard.press('Tab');
    onSelect = await page.evaluate(
      () => document.activeElement?.getAttribute('aria-label') === 'Select',
    );
  }
  expect(onSelect).toBe(true);
  await page.keyboard.press('Enter');

  const bar = page.getByRole('toolbar');
  await expect(bar).toBeVisible();
  await expect(page.getByRole('heading', { name: '1 selected' })).toBeVisible();
  await expect(bar.locator(':focus')).toHaveCount(1);
  await expect(page.getByRole('region', { name: 'Score details' })).toHaveCount(0);

  await page.keyboard.press('Escape');
  await expect(bar).toBeHidden();
  await expect(gaudete).toBeFocused();
});

test('Escape while picking in Favorites ends the picking and stays in Favorites', async ({
  page,
}) => {
  await imported(page);
  for (const title of [/Veni Emmanuel/, /Gaudete/])
    await tile(page, title).click({ modifiers: ['ControlOrMeta'] });
  const bar = page.getByRole('toolbar');
  await bar.getByRole('button', { name: 'Favorite' }).click();
  await expect(bar).toBeHidden();
  await section(page, 'Favorites').click();
  await expect(page.locator('.groups li')).toHaveCount(2);

  await tile(page, /Gaudete/).click({ modifiers: ['ControlOrMeta'] });
  await expect(page.getByRole('heading', { name: '1 selected' })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(bar).toBeHidden();
  // A Back the core took would show a moment later.
  await page.waitForTimeout(500);
  await expect(page.getByRole('heading', { name: 'Favorites', level: 1 })).toBeVisible();
  await expect(page.locator('.groups li')).toHaveCount(2);
});

test("the browser's Back while picking in All ends the picking and stays in the app", async ({
  page,
}) => {
  await imported(page);
  await tile(page, /Gaudete/).click({ modifiers: ['ControlOrMeta'] });
  const bar = page.getByRole('toolbar');
  await expect(bar).toBeVisible();
  await page.goBack();
  await expect(bar).toBeHidden();
  // A Back the core took would show a moment later.
  await page.waitForTimeout(500);
  await expect(page.getByRole('heading', { name: 'All scores', level: 1 })).toBeVisible();
  await expect(page.locator('.groups li')).toHaveCount(12);
});

test('Escape during a set tile drag ends the drag and stays in the set', async ({ page }) => {
  await imported(page);
  await newSet(page, 'Hold');
  for (const title of [/Veni Emmanuel/, /Gaudete/])
    await tile(page, title).click({ modifiers: ['ControlOrMeta'] });
  await page.getByRole('toolbar').getByRole('button', { name: 'Add to set' }).click();
  await page.getByRole('dialog').getByRole('button', { name: /Hold/ }).click();
  await section(page, 'Sets').click();
  await page.getByRole('button', { name: /^Hold/ }).first().click();
  await expect(page.getByRole('heading', { name: 'Hold', level: 1 })).toBeVisible();
  await screenSettled(page);
  const tiles = page.locator('ol.grid li');
  await expect(tiles).toHaveCount(2);
  const firstTitle = (await tiles.first().locator('.title').textContent())!.trim();
  const [first, second] = await middles(page);
  await page.mouse.move(first!.x, first!.y);
  await page.mouse.down();
  await page.mouse.move(second!.x, second!.y, { steps: 6 });
  await page.keyboard.press('Escape');
  await page.mouse.up();
  // A Back the core took would show a moment later.
  await page.waitForTimeout(500);
  await expect(page.getByRole('heading', { name: 'Hold', level: 1 })).toBeVisible();
  await expect(tiles.first()).toContainText(firstTitle);
});

test("the keyboard goes back to a set's Start when its score closes", async ({ page }) => {
  await imported(page);
  await newSet(page, 'Keys');
  await tile(page, /Gaudete/).click({ modifiers: ['ControlOrMeta'] });
  await page.getByRole('toolbar').getByRole('button', { name: 'Add to set' }).click();
  await page.getByRole('dialog').getByRole('button', { name: /Keys/ }).click();
  await section(page, 'Sets').click();
  await page.getByRole('button', { name: /^Keys/ }).first().click();
  const start = page.getByRole('button', { name: 'Start' });
  await start.focus();
  await page.keyboard.press('Enter');
  await expect(page.locator('main.viewer')).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(page.locator('main.viewer')).toBeHidden();
  await expect(start).toBeFocused();
});

/** The number of columns the Sets list lays its cards in. */
const setColumns = (page: Page) =>
  page
    .locator('ul.cards')
    .evaluate((list) => getComputedStyle(list).gridTemplateColumns.split(' ').length);

test("Relaxed shows each set's first pages, unnumbered, in two columns (#190, #210)", async ({
  page,
}) => {
  await imported(page);
  await newSet(page, 'Advent');
  await tile(page, /Gaudete/).click({ modifiers: ['ControlOrMeta'] });
  await tile(page, /Veni Emmanuel/).click({ modifiers: ['ControlOrMeta'] });
  await page.getByRole('toolbar').getByRole('button', { name: 'Add to set' }).click();
  await page
    .getByRole('dialog')
    .getByRole('button', { name: /Advent/ })
    .click();
  await newSet(page, 'Empty');
  await section(page, 'Sets').click();

  await page.getByRole('button', { name: 'More options' }).click();
  await page.getByRole('menuitem', { name: 'View' }).click();
  await page.getByRole('menuitemradio', { name: 'Relaxed' }).click();
  await expect(page.getByRole('menu')).toBeHidden();

  const advent = page.locator('ul.cards.relaxed li').filter({ hasText: 'Advent' });
  await expect(advent.locator('.previews > .thumb')).toHaveCount(2);
  await expect(page.locator('.page-number')).toHaveCount(0);
  await expect(advent).toContainText('2 pieces');
  const empty = page.locator('ul.cards.relaxed li').filter({ hasText: 'Empty' });
  await expect(empty.locator('.thumb.empty')).toBeVisible();
  // The pages are whole: as tall as A4 to their width.
  const box = (await advent.locator('.thumb').first().boundingBox())!;
  expect(box.height / box.width).toBeCloseTo(1.41, 1);
  expect(await setColumns(page)).toBe(2);
});

test('Escape closes the palette and not the score, and the pen keeps its colour over a reload (#247)', async ({
  page,
}) => {
  await imported(page);
  const button = (name: string) => page.getByRole('button', { name, exact: true });
  const draw = async () => {
    await page.locator('.groups li .more').first().click();
    await button('Open score').click();
    await button('Draw').click();
  };
  await draw();
  await button('More colors').click();
  await expect(button('Color 22')).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(button('Color 22')).toBeHidden();
  await button('Blue').click();
  await expect(button('Blue')).toHaveAttribute('aria-pressed', 'true');
  await button('Done').click();
  await page.keyboard.press('Escape');
  await expect(page.locator('main.viewer')).toHaveCount(0);
  await page.reload();
  await expect(page.locator('.groups li')).toHaveCount(12);
  if (await button('Open score').isHidden()) await page.locator('.groups li .more').first().click();
  await button('Open score').click();
  await button('Draw').click();
  await expect(button('Blue')).toHaveAttribute('aria-pressed', 'true');
});

test('set cards are put in order by holding and dragging, and archived under a heading that folds', async ({
  page,
}) => {
  await imported(page);
  await section(page, 'Sets').click();
  for (const name of ['Advent', 'Lent', 'Easter']) {
    await page.getByRole('button', { name: 'New set' }).click();
    const dialog = page.getByRole('dialog');
    await dialog.getByLabel('Name').fill(name);
    await dialog.getByRole('button', { name: 'Save set' }).click();
    await expect(page.getByRole('heading', { name })).toBeVisible();
    await section(page, 'Sets').click();
  }
  const names = page.locator('li.card .name');
  await expect(names).toHaveText(['Easter', 'Lent', 'Advent']);

  // The section is still coming in; a press lands on it once it has.
  await expect(page.locator('html[data-screen-change]')).toHaveCount(0);
  const first = (await page.locator('li.card').nth(0).boundingBox())!;
  const last = (await page.locator('li.card').nth(2).boundingBox())!;
  await page.mouse.move(first.x + 60, first.y + 60);
  await page.mouse.down();
  await expect(page.locator('li.card.dragged')).toHaveCount(1);
  await page.mouse.move(last.x + 60, last.y + 60, { steps: 6 });
  await page.mouse.up();
  await expect(names).toHaveText(['Lent', 'Advent', 'Easter']);

  await page.getByRole('button', { name: 'More actions for Advent' }).click();
  await page.getByRole('menuitem', { name: 'Archive' }).click();
  await expect(names).toHaveText(['Lent', 'Easter', 'Advent']);
  const heading = page.getByRole('button', { name: /^Archive/ });
  await heading.click();
  await expect(heading).toHaveAttribute('aria-expanded', 'false');
  await expect(names).toHaveText(['Lent', 'Easter']);

  // The order, the archive and the fold are kept.
  await page.reload();
  await section(page, 'Sets').click();
  await expect(names).toHaveText(['Lent', 'Easter']);
  await heading.click();
  await expect(names).toHaveText(['Lent', 'Easter', 'Advent']);
});
