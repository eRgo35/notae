import { expect, test, type Page } from '@playwright/test';
import { writeFileSync } from 'node:fs';
import { makeZip } from '../src/worker/zip-test-helpers';
import { SAMPLES_PATH } from './samples';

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

/** The canvases that hold a drawn page. */
const drawn = (page: Page) =>
  page.evaluate(
    () => [...document.querySelectorAll('canvas')].filter((canvas) => canvas.width > 0).length,
  );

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
      counts.sized += records.filter((r) => r.target instanceof HTMLCanvasElement).length;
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
  await page.locator('input[type=file]').setInputFiles(zip);
  await expect(page.getByRole('listitem')).toHaveCount(1);
  await page.getByRole('listitem').first().getByRole('button').click();
  await page.getByRole('button', { name: 'Open score' }).click();
  await expect(page.getByText('1 / 10')).toBeVisible();
}

test('opens a score, renders page 1, Escape closes', async ({ page }) => {
  await page.goto('/');
  await page.locator('input[type=file]').setInputFiles(SAMPLES_PATH);
  await expect(page.getByRole('listitem')).toHaveCount(12);
  await page.getByRole('button', { name: 'Silent Night' }).click();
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

test('keys and taps on the outer thirds turn the pages', async ({ page }) => {
  await page.setViewportSize({ width: 375, height: 740 });
  await openTenPages(page);
  await page.keyboard.press('ArrowRight');
  await expect(page.getByText('2 / 10')).toBeVisible();
  await page.keyboard.press('PageDown');
  await expect(page.getByText('3 / 10')).toBeVisible();
  await page.keyboard.press('ArrowLeft');
  await expect(page.getByText('2 / 10')).toBeVisible();

  const area = page.getByRole('img', { name: 'Page 2 of 10' });
  const box = await area.boundingBox();
  if (box === null) throw new Error('no page on screen');
  await page.mouse.click(box.x + box.width - 10, box.y + box.height / 2);
  await expect(page.getByText('3 / 10')).toBeVisible();
  await page.mouse.click(box.x + 10, box.y + box.height / 2);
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

  await page.getByRole('img', { name: 'Page 7 of 10' }).scrollIntoViewIfNeeded();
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
