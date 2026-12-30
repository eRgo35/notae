import { expect, test, type Page } from './fixtures';
import { readFileSync, writeFileSync } from 'node:fs';
import { sha256 } from '../src/worker/library';
import { makeZip } from '../src/worker/zip-test-helpers';
import { SAMPLES_PATH, withLibraryData } from './samples';

/** A PDF of [count] A4 pages, each a grey box, with no text. */
function pdfOfPages(count: number): Uint8Array {
  const objects: string[] = ['<< /Type /Catalog /Pages 2 0 R >>', ''];
  const kids: string[] = [];
  for (let i = 0; i < count; i++) {
    const page = objects.length + 1;
    const content = `0.6 g 72 ${100 + i * 60} 451 300 re f`;
    objects.push(
      `<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents ${page + 1} 0 R >>`,
      `<< /Length ${content.length} >>\nstream\n${content}\nendstream`,
    );
    kids.push(`${page} 0 R`);
  }
  objects[1] = `<< /Type /Pages /Kids [${kids.join(' ')}] /Count ${count} >>`;
  let pdf = '%PDF-1.4\n';
  const offsets = objects.map((object, i) => {
    const at = pdf.length;
    pdf += `${i + 1} 0 obj\n${object}\nendobj\n`;
    return at;
  });
  const xref = pdf.length;
  pdf += `xref\n0 ${objects.length + 1}\n0000000000 65535 f \n`;
  for (const at of offsets) pdf += `${String(at).padStart(10, '0')} 00000 n \n`;
  pdf += `trailer\n<< /Size ${objects.length + 1} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n`;
  return new TextEncoder().encode(pdf);
}

/** The canvases that hold a drawn page: the pages' own, not their thumbnails or a big page's preview cover. */
const drawn = (page: Page) =>
  page.evaluate(
    () =>
      [...document.querySelectorAll('.area canvas:not(.cover)')].filter(
        (canvas) => (canvas as HTMLCanvasElement).width > 0,
      ).length,
  );

/** The number in the PDF of the one page on screen, by where pdfOfPages drew its box; null with no box drawn. */
const shownPage = (page: Page) =>
  page.evaluate(() => {
    const canvas = document.querySelector<HTMLCanvasElement>('.area canvas');
    if (canvas === null || canvas.width === 0) return null;
    const { width, height } = canvas;
    const column = canvas.getContext('2d')?.getImageData(width >> 1, 0, 1, height).data ?? [];
    let below = 0;
    while (below < height && column[(height - 1 - below) * 4] === 255) below++;
    return below === height ? null : Math.round(((below / height) * 842 - 100) / 60) + 1;
  });

/**
 * Counts in `window.notaePdf` the pdf.js workers made and ended, one per open document, and the
 * times a canvas was sized: each draw and each release sets its width.
 */
async function recordPdf(page: Page): Promise<void> {
  await page.addInitScript(() => {
    const counts = { made: 0, ended: 0, sized: 0 };
    Object.assign(window, { notaePdf: counts });
    const Base = Worker;
    const ended = new WeakSet<Worker>();
    window.Worker = class extends Base {
      private pdf: boolean;
      constructor(url: string | URL, options?: WorkerOptions) {
        super(url, options);
        this.pdf = String(url).includes('pdf.worker');
        if (this.pdf) counts.made++;
      }
      override terminate(): void {
        if (this.pdf && !ended.has(this)) {
          ended.add(this);
          counts.ended++;
        }
        super.terminate();
      }
    };
    new MutationObserver((records) => {
      // The pages' canvases, not the thumbnails beside them.
      counts.sized += records.filter(
        (r) => r.target instanceof HTMLCanvasElement && r.target.closest('.area') !== null,
      ).length;
    }).observe(document, { subtree: true, attributes: true, attributeFilter: ['width'] });
  });
}

const pdfCounts = (page: Page) =>
  page.evaluate(
    () =>
      (window as unknown as { notaePdf: { made: number; ended: number; sized: number } }).notaePdf,
  );

async function openTenPages(page: Page): Promise<void> {
  const zip = test.info().outputPath('ten.zip');
  writeFileSync(zip, await makeZip([{ name: 'Ten pages.pdf', data: pdfOfPages(10) }]));
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(zip);
  await expect(page.getByRole('listitem')).toHaveCount(1);
  await page
    .getByRole('listitem')
    .first()
    .getByRole('button', { name: /^More actions/ })
    .click();
  await page.getByRole('button', { name: 'Open score' }).click();
  await expect(page.getByText('1 / 10')).toBeVisible();
}

test('opens a score, renders page 1, Escape closes', async ({ page }) => {
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
  await expect(page.getByRole('listitem')).toHaveCount(12);
  await page.getByRole('button', { name: 'More actions for Silent Night' }).click();
  await page.getByRole('button', { name: 'Open score' }).click();

  const first = page.getByRole('img', { name: 'Page 1 of 1' });
  await expect(first).toBeVisible();
  await expect.poll(() => drawn(page)).toBe(1);
  // No back-fill while a score is open: the score is on screen alone.
  await expect(page.getByRole('listitem')).toHaveCount(0);

  await page.keyboard.press('Escape');
  await expect(first).toBeHidden();
  await expect(page.getByRole('heading', { name: 'Silent Night' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Open score' })).toBeVisible();
});

test('closing the score leaves the library where it was, with the details over it', async ({
  page,
}) => {
  // 150 scores need scrolling.
  await page.setViewportSize({ width: 1280, height: 600 });
  const zip = test.info().outputPath('many.zip');
  const pdf = pdfOfPages(1);
  // Each file differs, or the scan takes them for one score.
  const distinct = (i: number) => Uint8Array.from([...pdf, ...new TextEncoder().encode(`%${i}\n`)]);
  const names = Array.from({ length: 150 }, (_, i) => `Score ${String(i).padStart(3, '0')}.pdf`);
  writeFileSync(zip, await makeZip(names.map((name, i) => ({ name, data: distinct(i) }))));
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(zip);
  await expect(page.getByRole('listitem')).toHaveCount(150, { timeout: 30_000 });
  const score = page.getByRole('button', { name: /^Score 120/ });
  // Scrolled by the page: WebKit's inspector does not scroll to a row it has not drawn yet (content-visibility: auto).
  await score.evaluate((element) => element.scrollIntoView({ block: 'center' }));
  const scrolled = await page.evaluate(() => document.documentElement.scrollTop);
  expect(scrolled).toBeGreaterThan(0);

  await page.getByRole('button', { name: 'More actions for Score 120' }).click();
  await expect(page.getByRole('button', { name: 'Open score' })).toBeVisible();
  await expect(score).toBeInViewport();
  // Once the details have slid in: a click on Open score while it still moves is retried by Playwright, which scrolls
  // the page to it, away from the place measured below (#185).
  await page.evaluate(() =>
    Promise.all(
      document
        .getAnimations()
        .filter((animation) => animation.effect?.getComputedTiming().endTime !== Infinity)
        .map((animation) => animation.finished.catch(() => undefined)),
    ),
  );
  // Read on a little: the place to come back to is not where the card was put. At once, not by the wheel, whose
  // smooth scroll WebKit can hold up on a busy machine for longer than any wait for it to rest (#185).
  await page.evaluate(() => window.scrollBy({ top: 150, behavior: 'instant' }));
  // The place is where the score is on the screen, not the scroll: scores out of view are laid out at an estimated
  // height (content-visibility), which can change while the score is open (#185).
  const top = () => score.evaluate((element) => Math.round(element.getBoundingClientRect().top));
  await page.evaluate(
    () => new Promise((resolve) => requestAnimationFrame(() => requestAnimationFrame(resolve))),
  );
  const place = await top();
  await page.getByRole('button', { name: 'Open score' }).click();
  await expect(page.getByRole('img', { name: 'Page 1 of 1' })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(page.getByRole('button', { name: 'Open score' })).toBeVisible();
  await expect(score).toBeInViewport();
  await expect.poll(top).toBe(place);
});

test('keys and taps on the outer thirds turn the pages', async ({ page }) => {
  await page.setViewportSize({ width: 375, height: 740 });
  await openTenPages(page);
  await page.keyboard.press('ArrowRight');
  await expect(page.getByText('2 / 10')).toBeVisible();
  await page.keyboard.press('PageDown');
  await expect(page.getByText('3 / 10')).toBeVisible();
  await page.keyboard.press('ArrowLeft');
  await expect(page.getByText('2 / 10')).toBeVisible();

  // A turned page slides in (slideIn): a locator's click waits for it to rest, where a box read at once is off to the side.
  const second = page.getByRole('img', { name: 'Page 2 of 10' });
  const box = await second.boundingBox();
  if (box === null) throw new Error('no page on screen');
  await second.click({ position: { x: box.width - 10, y: box.height / 2 } });
  await expect(page.getByText('3 / 10')).toBeVisible();
  await page
    .getByRole('img', { name: 'Page 3 of 10' })
    .click({ position: { x: 10, y: box.height / 2 } });
  await expect(page.getByText('2 / 10')).toBeVisible();
  await expect.poll(() => drawn(page)).toBe(1);

  await page.getByRole('button', { name: 'Back' }).click();
  await expect(page.getByRole('button', { name: 'Open score' })).toBeVisible();
});

test('scroll mode keeps canvases only near the screen', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 800 });
  await openTenPages(page);
  await page.getByRole('button', { name: 'Page layout and size' }).click();
  await page.getByRole('button', { name: 'Scroll' }).click();
  await page.getByRole('button', { name: 'Page layout and size' }).click();
  await page.getByRole('button', { name: '1 page' }).click();
  await page.getByRole('button', { name: 'Page layout and size' }).click();
  await page.getByRole('button', { name: 'Fit width' }).click();

  await expect(page.getByRole('img', { name: 'Page 10 of 10' })).toBeAttached();
  await expect.poll(() => drawn(page)).toBeGreaterThan(0);
  expect(await drawn(page)).toBeLessThanOrEqual(4);

  // Going from two pages to one builds the list anew, which may take the page found first away.
  await expect(() =>
    page.getByRole('img', { name: 'Page 7 of 10' }).scrollIntoViewIfNeeded({ timeout: 1_000 }),
  ).toPass();
  await expect(page.getByText('7 / 10')).toBeVisible();
  await expect.poll(() => drawn(page)).toBeGreaterThan(0);
  expect(await drawn(page)).toBeLessThanOrEqual(4);

  // The look is kept: the View menu marks it.
  await page.getByRole('button', { name: 'Page layout and size' }).click();
  await expect(page.getByRole('button', { name: 'Scroll' })).toHaveAttribute(
    'aria-pressed',
    'true',
  );
});

test('a new look keeps the score open and its pages drawn', async ({ page }) => {
  await recordPdf(page);
  await page.setViewportSize({ width: 1280, height: 800 });
  await openTenPages(page);
  await expect(page.getByRole('img', { name: 'Page 2 of 10' })).toBeVisible();
  await expect.poll(() => drawn(page)).toBe(2);
  // A big page shows its quick preview first, then sizes its canvas again for the sharp draw: the count is
  // whole once no preview covers a page.
  await expect(page.locator('.area canvas.cover:not([hidden])')).toHaveCount(0);
  await page.waitForTimeout(500);
  const before = await pdfCounts(page);
  expect(before.sized).toBeGreaterThan(0);

  // Auto is fit page here: picking Fit pages changes the stored look, not what is on screen.
  await page.getByRole('button', { name: 'Page layout and size' }).click();
  await page.getByRole('button', { name: 'Fit pages' }).click();
  await expect(page.getByRole('dialog')).toBeHidden();
  await page.waitForTimeout(500);
  const after = await pdfCounts(page);
  expect(after.made).toBe(before.made);
  expect(after.sized).toBe(before.sized);

  await page.getByRole('button', { name: 'Page layout and size' }).click();
  await page.getByRole('button', { name: 'Scroll' }).click();
  await expect(page.getByRole('img', { name: 'Page 10 of 10' })).toBeAttached();
  expect((await pdfCounts(page)).made).toBe(before.made);
});

test('a score closed while it opens leaves no pdf.js worker behind', async ({ page }) => {
  await recordPdf(page);
  await openTenPages(page);
  await page.getByRole('button', { name: 'Back' }).click();
  // Its thumbnail is drawn: the back-fill is done with its own document.
  await expect(page.getByRole('listitem').first().locator('img')).toBeVisible({ timeout: 20_000 });
  await expect.poll(async () => (await pdfCounts(page)).ended).toBe((await pdfCounts(page)).made);

  // The worker's script comes slowly: the score is closed before it opens.
  await page.route('**/pdf.worker*', async (route) => {
    await new Promise((resolve) => setTimeout(resolve, 1500));
    await route.continue();
  });
  const made = (await pdfCounts(page)).made;
  await page.getByRole('button', { name: 'Open score' }).click();
  await expect.poll(async () => (await pdfCounts(page)).made).toBe(made + 1);
  await page.keyboard.press('Escape');
  await expect(page.getByRole('button', { name: 'Open score' })).toBeVisible();
  await expect.poll(async () => (await pdfCounts(page)).ended, { timeout: 10_000 }).toBe(made + 1);
});

test('each version shows its own pages, and All pages the whole score', async ({ page }) => {
  await page.setViewportSize({ width: 375, height: 740 });
  const zip = test.info().outputPath('sets.zip');
  // Out of order, page 2 in both, and page 4 in neither.
  const entry = {
    chant_pages: [
      [5, 5],
      [1, 2],
    ],
    modern_pages: [[2, 3]],
  };
  // Its set goes past the end: the whole score shows, with no choice.
  const broken = { chant_pages: [[1, 2]], modern_pages: [[3, 9]] };
  const versions = {
    versions: [
      { name: 'Cyfrowa', pages: [[1, 2]] },
      { name: 'Skan', pages: [[3, 4]] },
    ],
  };
  const scores = [
    { name: '1 - Sets.pdf', data: pdfOfPages(5), entry: { number: 1, ...entry } },
    { name: '2 - Broken.pdf', data: pdfOfPages(6), entry: { number: 2, ...broken } },
    { name: '3 - Versions.pdf', data: pdfOfPages(4), entry: { number: 3, ...versions } },
  ];
  writeFileSync(zip, await makeZip(await withLibraryData(scores)));
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(zip);
  await page
    .getByRole('listitem')
    .first()
    .getByRole('button', { name: /^More actions/ })
    .click();
  await page.getByRole('button', { name: 'Open score' }).click();
  await expect(page.getByText('Chant · 1 / 3')).toBeVisible();
  await expect.poll(() => shownPage(page)).toBe(5);
  await page.keyboard.press('ArrowRight');
  await expect(page.getByText('Chant · 2 / 3')).toBeVisible();
  await expect.poll(() => shownPage(page)).toBe(1);

  const pick = async (version: string) => {
    await page.getByRole('button', { name: 'Page layout and size' }).click();
    await page.getByRole('button', { name: version }).click();
  };
  await pick('Modern');
  await expect(page.getByText('Modern · 1 / 2')).toBeVisible();
  await expect.poll(() => shownPage(page)).toBe(2);
  await page.keyboard.press('ArrowRight');
  await expect.poll(() => shownPage(page)).toBe(3);
  // The last page of the set: there is no next piece.
  await page.keyboard.press('ArrowRight');
  await expect(page.getByText('Modern · 2 / 2')).toBeVisible();

  await pick('All pages');
  await expect(page.getByText('All pages · 1 / 5')).toBeVisible();
  await expect.poll(() => shownPage(page)).toBe(1);

  await page.getByRole('button', { name: 'Back' }).click();
  await page.getByRole('button', { name: 'Next score' }).click();
  await expect(page.getByRole('heading', { name: 'Broken' })).toBeVisible();
  await page.getByRole('button', { name: 'Open score' }).click();
  await expect(page.getByText('1 / 6', { exact: true })).toBeVisible();
  await expect.poll(() => shownPage(page)).toBe(1);
  await page.getByRole('button', { name: 'Page layout and size' }).click();
  await expect(page.getByRole('button', { name: 'All pages' })).toHaveCount(0);
  await page.keyboard.press('Escape');

  // Named versions; All pages, chosen in another score, stays chosen.
  await page.getByRole('button', { name: 'Back' }).click();
  await page.getByRole('button', { name: 'Next score' }).click();
  await expect(page.getByRole('heading', { name: 'Versions' })).toBeVisible();
  await page.getByRole('button', { name: 'Open score' }).click();
  await expect(page.getByText('All pages · 1 / 4')).toBeVisible();
  await pick('Skan');
  await expect(page.getByText('Skan · 1 / 2')).toBeVisible();
  await expect.poll(() => shownPage(page)).toBe(3);

  // A score without a version of that name opens its first.
  await page.getByRole('button', { name: 'Back' }).click();
  await page.getByRole('button', { name: 'Previous score' }).click();
  await expect(page.getByRole('heading', { name: 'Broken' })).toBeVisible();
  await page.getByRole('button', { name: 'Previous score' }).click();
  await expect(page.getByRole('heading', { name: 'Sets' })).toBeVisible();
  await page.getByRole('button', { name: 'Open score' }).click();
  await expect(page.getByText('Chant · 1 / 3')).toBeVisible();
  await expect.poll(() => shownPage(page)).toBe(5);
});

test('a score shows line by line, and goes back to its page', async ({ page }) => {
  await recordPdf(page);
  await page.setViewportSize({ width: 375, height: 740 });
  const scores = [
    { name: '1 - Old Hundredth.pdf', data: pdfOfPages(5), entry: { notation: { modern: 'a' } } },
    { name: '2 - Broken.pdf', data: pdfOfPages(6), entry: { notation: { modern: 'b' } } },
  ];
  const notation = async (of: Uint8Array) => `.notae/notation/${await sha256(of)}/modern.pdf`;
  const entries = [
    ...(await withLibraryData(scores)),
    // Drawn by `notae build --notation` from docs/store/samples/sources/02 - Old Hundredth.ly.
    { name: await notation(pdfOfPages(5)), data: readFileSync('e2e/lines.pdf') },
    { name: await notation(pdfOfPages(6)), data: 'not a PDF' },
  ];
  const zip = test.info().outputPath('lines.ntz');
  writeFileSync(zip, await makeZip(entries));
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(zip);
  await page
    .getByRole('listitem')
    .first()
    .getByRole('button', { name: /^More actions/ })
    .click();
  await page.getByRole('button', { name: 'Open score' }).click();
  await expect(page.getByText('1 / 5')).toBeVisible();
  await page.keyboard.press('ArrowRight');
  await expect(page.getByText('2 / 5')).toBeVisible();

  const toggle = async () => {
    await page.getByRole('button', { name: 'Page layout and size' }).click();
    await page.getByRole('switch', { name: 'Line by line' }).click();
    await expect(page.getByRole('dialog')).toBeHidden();
  };
  await toggle();
  const second = page.getByRole('img', { name: 'Line 2 of 5' });
  await expect(second).toBeVisible();
  // A score with no versions names none, and lines are not counted.
  await expect(page.locator('.viewer .bar p')).toHaveCount(0);
  await expect.poll(() => drawn(page)).toBe(5);
  // 520 points wide and 76 high, across the window.
  const box = await second.boundingBox();
  expect(box?.width).toBeGreaterThan(350);
  expect((box?.height ?? 0) / (box?.width ?? 1)).toBeCloseTo(76 / 520, 2);

  await toggle();
  await expect(page.getByText('2 / 5')).toBeVisible();
  await expect.poll(() => shownPage(page)).toBe(2);
  // The notation file's document is closed, the score's is open.
  await expect
    .poll(async () => {
      const { made, ended } = await pdfCounts(page);
      return made - ended;
    })
    .toBe(1);

  await page.getByRole('button', { name: 'Back' }).click();
  await page.getByRole('button', { name: 'Next score' }).click();
  await expect(page.getByRole('heading', { name: 'Broken' })).toBeVisible();
  await page.getByRole('button', { name: 'Open score' }).click();
  await expect(page.getByText('1 / 6')).toBeVisible();
  await toggle();
  await expect(page.getByText('Line by line could not be opened')).toBeVisible();
  await expect(page.getByText('1 / 6')).toBeVisible();
  await expect.poll(() => shownPage(page)).toBe(1);
});

test('on a phone the notes fill the width, the page centred with nothing to scroll to (#217)', async ({
  page,
}) => {
  await page.setViewportSize({ width: 412, height: 800 });
  const data = pdfOfPages(5);
  // 90 mm of lines and 3.5 mm of blank on each side: 97 mm, 275 points.
  const lines = new TextEncoder().encode(
    new TextDecoder().decode(pdfOfPages(3)).replaceAll('[0 0 595 842]', '[0 0 275 842]'),
  );
  const zip = test.info().outputPath('phone.ntz');
  writeFileSync(
    zip,
    await makeZip([
      ...(await withLibraryData([
        { name: 'Phone.pdf', data, entry: { notation: { modern: 'a', widths: [90] } } },
      ])),
      { name: `.notae/notation/${await sha256(data)}/modern-90.pdf`, data: lines },
    ]),
  );
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(zip);
  await expect(page.getByRole('listitem')).toHaveCount(1);
  await page
    .getByRole('listitem')
    .first()
    .getByRole('button', { name: /^More actions/ })
    .click();
  await page.getByRole('button', { name: 'Open score' }).click();
  await page.getByRole('button', { name: 'Page layout and size' }).click();
  await page.getByRole('switch', { name: 'Line by line' }).click();
  const first = page.getByRole('img', { name: 'Line 1 of 3' });
  await expect(first).toBeVisible();
  const at = await page.locator('.lines').evaluate((node) => {
    node.scrollLeft = 50;
    const box = node.getBoundingClientRect();
    return { left: box.left, width: node.clientWidth, scrolled: node.scrollLeft };
  });
  expect(at.scrolled).toBe(0);
  const line = (await first.boundingBox())!;
  // The lines 396 px wide, 8 px from the edges; the blank beside them past the edges, as much on each side.
  expect((line.width * 90) / 97).toBeCloseTo(396, -1);
  expect(line.width).toBeGreaterThan(at.width);
  expect(at.left - line.x).toBeCloseTo(line.x + line.width - at.left - at.width, 0);
});

test('with Native notation on, a score opens line by line, fitted, in the app colours', async ({
  page,
}) => {
  const data = pdfOfPages(5);
  const entry = { notation: { modern: 'a', widths: [60, 120, 180, 270] } };
  const lines = readFileSync('e2e/lines.pdf');
  const folder = `.notae/notation/${await sha256(data)}`;
  const zip = test.info().outputPath('native.ntz');
  writeFileSync(
    zip,
    await makeZip([
      ...(await withLibraryData([{ name: 'Native.pdf', data, entry }])),
      ...[60, 120, 180, 270].map((width) => ({
        name: `${folder}/modern-${width}.pdf`,
        data: lines,
      })),
    ]),
  );
  await page.emulateMedia({ colorScheme: 'light' });
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(zip);
  // Settings once the library is in: the import ending shows the library, over Settings opened before it.
  await expect(page.getByRole('listitem')).toHaveCount(1);
  await page.getByRole('button', { name: 'Settings' }).click();
  await page.getByRole('button', { name: /^Opening scores/ }).click();
  const native = page.getByRole('radio', { name: 'Line by line' });
  await native.click();
  await expect(native).toBeChecked();
  await page.getByRole('button', { name: 'Back to library' }).click();
  await page
    .getByRole('listitem')
    .first()
    .getByRole('button', { name: /^More actions/ })
    .click();
  await page.getByRole('button', { name: 'Open score' }).click();

  const first = page.getByRole('img', { name: 'Line 1 of 5' });
  await expect(first).toBeVisible();
  // A drawing made for a width is centred at the notation size, 24 px or more from the edges, on the
  // app's background, not a white sheet.
  const area = await page.evaluate(() => {
    const lines = document.querySelector('.lines')!;
    const box = lines.getBoundingClientRect();
    return {
      left: box.left,
      right: box.left + lines.clientWidth,
      bg: getComputedStyle(document.body).backgroundColor,
    };
  });
  const before = (await first.boundingBox())!;
  expect(before.x - area.left).toBeGreaterThanOrEqual(24);
  expect(before.x - area.left).toBeCloseTo(area.right - before.x - before.width, 0);
  await expect(page.locator('.lines')).toHaveCSS('background-color', area.bg);
  expect(area.bg).not.toBe('rgb(255, 255, 255)');
  // Larger notation: the core keeps it, and the notes grow.
  await page.getByRole('button', { name: 'Page layout and size' }).click();
  await expect(page.locator('.stepper output')).toHaveText('65%');
  await page.getByRole('button', { name: 'Larger notation' }).click();
  await expect(page.locator('.stepper output')).toHaveText('80%');
  await page.keyboard.press('Escape');
  await expect
    .poll(async () => (await first.boundingBox())?.height ?? 0)
    .toBeGreaterThan(before.height * 1.1);

  /** The colours of the first line's opaque pixels, how many are clear, and the text colour. */
  const colours = () =>
    page.evaluate(() => {
      const canvas = document.querySelector('.lines canvas') as HTMLCanvasElement;
      const { data } = canvas.getContext('2d')!.getImageData(0, 0, canvas.width, canvas.height);
      const opaque = new Set<string>();
      let clear = 0;
      for (let i = 0; i < data.length; i += 4) {
        if (data[i + 3] === 0) clear++;
        if (data[i + 3] === 255) opaque.add(`rgb(${data[i]}, ${data[i + 1]}, ${data[i + 2]})`);
      }
      return { opaque: [...opaque], clear: clear > 0, text: getComputedStyle(document.body).color };
    });
  /** Drawn in the text colour only, clear around it: the text colour, once so. */
  const inked = async () => {
    const now = await colours();
    return now.clear && now.opaque.length === 1 && now.opaque[0] === now.text ? now.text : null;
  };
  await expect.poll(inked).not.toBeNull();
  const light = await inked();
  expect(light).not.toBe('rgb(0, 0, 0)');
  // In dark mode the notes are light.
  await page.emulateMedia({ colorScheme: 'dark' });
  await expect.poll(async () => [light, null].includes(await inked())).toBe(false);

  // White background: black on white in the dark theme, across the whole score area.
  const white = page.getByRole('switch', { name: 'White background' });
  await page.getByRole('button', { name: 'Page layout and size' }).click();
  await white.click();
  await expect(page.getByRole('dialog')).toBeHidden();
  await expect.poll(async () => (await colours()).opaque).toContain('rgb(0, 0, 0)');
  expect((await colours()).clear).toBe(false);
  await expect(page.locator('.lines')).toHaveCSS('background-color', 'rgb(255, 255, 255)');
  // In the light theme it is neither offered nor applied: the app's background, the notes in its text colour.
  await page.emulateMedia({ colorScheme: 'light' });
  await expect.poll(inked).toBe(light);
  await page.getByRole('button', { name: 'Page layout and size' }).click();
  await expect(white).toHaveCount(0);
  await page.keyboard.press('Escape');
  await page.emulateMedia({ colorScheme: 'dark' });
  await page.getByRole('button', { name: 'Page layout and size' }).click();
  await white.click();
  await expect.poll(inked).not.toBeNull();

  // The View menu's switch shows the PDF of this score.
  await page.getByRole('button', { name: 'Page layout and size' }).click();
  await page.getByRole('switch', { name: 'Line by line' }).click();
  await expect(page.getByText('1 / 5')).toBeVisible();
});

test('the keyboard scrolls the pages and the lines without a click on them', async ({ page }) => {
  await page.setViewportSize({ width: 375, height: 240 });
  const data = pdfOfPages(5);
  const entry = { notation: { modern: 'a' } };
  const lines = readFileSync('e2e/lines.pdf');
  const zip = test.info().outputPath('keys.ntz');
  writeFileSync(
    zip,
    await makeZip([
      ...(await withLibraryData([{ name: 'Keys.pdf', data, entry }])),
      { name: `.notae/notation/${await sha256(data)}/modern.pdf`, data: lines },
    ]),
  );
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(zip);
  await page
    .getByRole('listitem')
    .first()
    .getByRole('button', { name: /^More actions/ })
    .click();
  await page.getByRole('button', { name: 'Open score' }).click();
  const menu = page.getByRole('button', { name: 'Page layout and size' });
  const top = () =>
    page.evaluate(() => {
      const list = document.querySelector('.lines, .scroll') as HTMLElement;
      return { at: Math.round(list.scrollTop), end: list.scrollHeight - list.clientHeight };
    });
  const at = async () => (await top()).at;
  const press = (key: string) => page.keyboard.press(key);

  const scrolls = async () => {
    // As after picking with the keyboard: the View button has the focus.
    await menu.focus();
    await press('ArrowDown');
    await expect.poll(at).toBe(40);
    await press('ArrowDown');
    await expect.poll(at).toBe(80);
    await press('ArrowUp');
    await expect.poll(at).toBe(40);
    await press('End');
    const { end } = await top();
    await expect.poll(async () => Math.abs((await at()) - end)).toBeLessThan(2);
    await press('Home');
    await expect.poll(at).toBe(0);

    // A focused button keeps Space: the menu opens, and keeps its arrows.
    await press('Space');
    await expect(page.getByRole('dialog')).toBeVisible();
    await press('ArrowDown');
    await press('End');
    expect(await at()).toBe(0);
    await press('Escape');
    await expect(page.getByRole('dialog')).toBeHidden();

    // With the focus nowhere Space scrolls by most of the window, and with Shift back.
    await page.evaluate(() => (document.activeElement as HTMLElement).blur());
    await press('Space');
    await expect.poll(at).toBeGreaterThan(80);
    await press('Shift+Space');
    await expect.poll(at).toBe(0);
  };

  await menu.click();
  await page.getByRole('button', { name: 'Scroll' }).click();
  await expect(page.locator('.scroll')).toBeVisible();
  await scrolls();

  await menu.click();
  await page.getByRole('switch', { name: 'Line by line' }).click();
  await expect(page.getByRole('img', { name: 'Line 1 of 5' })).toBeVisible();
  await scrolls();
});

for (const [width, height, title] of [
  [375, 740, 'Lobe den Herren'],
  [1280, 800, 'Silent Night'],
] as const) {
  test(`one click opens that score at ${width} px`, async ({ page }) => {
    await page.setViewportSize({ width, height });
    await page.goto('/');
    await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
    await expect(page.getByRole('listitem')).toHaveCount(12);
    await page.locator('.groups li .row').filter({ hasText: title }).click();
    await expect(page.locator('main.viewer h1')).toHaveText(title);
  });
}

test("in a set on a phone the viewer's bar shows the title and every button (#240)", async ({
  page,
}) => {
  await page.setViewportSize({ width: 375, height: 740 });
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
  await expect(page.getByRole('status').filter({ hasText: /^Finished:/ })).toBeVisible({
    timeout: 30_000,
  });
  await page.getByRole('navigation').getByRole('button', { name: /^Sets/ }).click();
  await page.getByRole('button', { name: 'New set' }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('Name').fill('Advent');
  await dialog.getByRole('button', { name: 'Save set' }).click();
  await page.getByRole('button', { name: 'Add pieces' }).click();
  await dialog.getByRole('button', { name: 'Add 2 Old Hundredth to set' }).click();
  await dialog.getByRole('button', { name: 'Done' }).click();
  await page.getByRole('button', { name: 'Start' }).click();

  const viewer = page.locator('main.viewer');
  const title = (await viewer.locator('h1').boundingBox())!;
  expect(title.width).toBeGreaterThan(100);
  const library = (await viewer.getByRole('button', { name: 'Library' }).boundingBox())!;
  expect(library.x + library.width).toBeLessThanOrEqual(375);
});

test('All pages shows every version line by line, and a mark on a line is kept', async ({
  page,
}) => {
  await page.setViewportSize({ width: 1280, height: 900 });
  const data = pdfOfPages(4);
  const lines = readFileSync('e2e/lines.pdf');
  const versions = [
    { name: 'Chant', pages: [[1, 2]] },
    { name: 'Modern', pages: [[3, 4]] },
  ];
  const entry = { notation: { chant: 'a', modern: 'b' }, versions };
  const folder = `.notae/notation/${await sha256(data)}`;
  const zip = test.info().outputPath('both.ntz');
  writeFileSync(
    zip,
    await makeZip([
      ...(await withLibraryData([{ name: 'Both.pdf', data, entry }])),
      { name: `${folder}/chant.pdf`, data: lines },
      { name: `${folder}/modern.pdf`, data: lines },
    ]),
  );
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(zip);
  await page
    .getByRole('listitem')
    .first()
    .getByRole('button', { name: /^More actions/ })
    .click();
  await page.getByRole('button', { name: 'Open score' }).click();
  await expect(page.getByText('1 / 2')).toBeVisible();
  await page.getByRole('button', { name: 'Page layout and size' }).click();
  await page.getByRole('button', { name: 'All pages' }).click();
  await expect(page.getByText('1 / 4')).toBeVisible();
  await page.getByRole('button', { name: 'Line by line' }).click();
  // The chant's five lines, then the modern's.
  await expect(page.getByRole('img', { name: 'Line 6 of 10' })).toBeAttached();

  await page.getByRole('button', { name: 'Draw', exact: true }).click();
  const line = page.getByRole('img', { name: 'Line 7 of 10' });
  await line.scrollIntoViewIfNeeded();
  const box = (await line.boundingBox())!;
  await page.mouse.move(box.x + box.width * 0.3, box.y + box.height * 0.5);
  await page.mouse.down();
  await page.mouse.move(box.x + box.width * 0.6, box.y + box.height * 0.6, { steps: 4 });
  await page.mouse.up();
  const mark = page.locator('.line:nth-child(7) .layer polyline');
  await expect(mark).toHaveCount(1);
  await expect(page.locator('main.viewer')).not.toHaveAttribute('data-saving');

  await page.reload();
  await page.getByRole('button', { name: 'Open score' }).click();
  await page.getByRole('button', { name: 'Line by line' }).click();
  await expect(mark).toHaveCount(1);
  await expect(page.locator('.layer polyline')).toHaveCount(1);
});
