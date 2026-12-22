import { expect, test, type Page, tourSkipped } from './fixtures';
import { SAMPLES, SAMPLES_PATH, withoutLast } from './samples';

// scripts/zip-server.mjs, started by playwright.config.ts; it wants the e2e build's key.
const SERVER = 'http://127.0.0.1:8787';

/** Records the type of every message the page posts to a Worker, in `window.notaePosts`. */
async function recordPosts(page: Page): Promise<void> {
  await page.addInitScript(() => {
    const posts: unknown[] = [];
    Object.assign(window, { notaePosts: posts });
    const post = Worker.prototype.postMessage;
    Worker.prototype.postMessage = function (this: Worker, ...args: unknown[]) {
      posts.push((args[0] as { type?: unknown } | null)?.type);
      return (post as (...a: unknown[]) => void).apply(this, args);
    };
  });
}

const posts = (page: Page) =>
  page.evaluate(() => (window as unknown as { notaePosts: unknown[] }).notaePosts);

async function expectEveryThumbnail(page: Page): Promise<void> {
  const rows = page.getByRole('listitem');
  await expect(rows).toHaveCount(12);
  for (let i = 0; i < 12; i++) {
    const row = rows.nth(i);
    await row.scrollIntoViewIfNeeded();
    await expect(row.locator('img')).toBeVisible({ timeout: 20_000 });
  }
}

test('thumbnails appear after the scan and stay after a reload', async ({ page }) => {
  await recordPosts(page);
  await page.goto('/');
  // The samples have no sidecar: every thumbnail is drawn in the browser.
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
  await expectEveryThumbnail(page);
  expect(await posts(page)).toContain('storeThumbnail');

  await page.reload();
  await expectEveryThumbnail(page);
  // Time for a back-fill to start, had anything been left to do.
  await page.waitForTimeout(3000);
  expect(await posts(page)).not.toContain('storeThumbnail');
});

test('text from the PDF is searchable after back-fill', async ({ page }) => {
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
  await expect(page.getByRole('listitem')).toHaveCount(12);

  await tourSkipped(page);
  await page.keyboard.press('ControlOrMeta+k');
  // Only in the second verse of Veni Emmanuel, below the music.
  await page.getByRole('searchbox').fill('sapientia');
  await expect(page.getByRole('listitem')).toHaveCount(1, { timeout: 20_000 });
  await expect(page.getByRole('listitem')).toContainText('Veni');
});

/** Counts the back-fill lists the core's Worker posts, in `window.notaeBackfills`. */
async function countBackfills(page: Page): Promise<void> {
  await page.addInitScript(() => {
    Object.assign(window, { notaeBackfills: 0 });
    const Original = Worker;
    window.Worker = class extends Original {
      constructor(...args: ConstructorParameters<typeof Worker>) {
        super(...args);
        this.addEventListener('message', (event: MessageEvent<{ type?: unknown } | null>) => {
          if (event.data?.type !== 'backfill') return;
          const w = window as unknown as { notaeBackfills: number };
          w.notaeBackfills++;
        });
      }
    };
  });
}

const backfills = (page: Page) =>
  page.evaluate(() => (window as unknown as { notaeBackfills: number }).notaeBackfills);

test('a rescan and a link update each end with a back-fill list', async ({ page }, info) => {
  const name = `${info.project.name}-${info.repeatEachIndex}-backfill.zip`;
  const put = async (bytes: Uint8Array) =>
    expect(
      (await fetch(`${SERVER}/__zip/${name}`, { method: 'PUT', body: bytes as BlobPart })).status,
    ).toBe(204);
  await put(SAMPLES);
  await countBackfills(page);
  await page.goto('/');
  await page.getByRole('button', { name: /^Link/ }).click();
  await page.getByLabel('Paste the link to the ZIP').fill(`${SERVER}/${name}`);
  await page.getByRole('button', { name: 'Download' }).click();
  await expect(page.getByRole('listitem')).toHaveCount(12);
  await expect.poll(() => backfills(page)).toBeGreaterThanOrEqual(2); // at start, after the import's scan
  let before = await backfills(page);

  await page.getByRole('button', { name: 'Library', exact: true }).click();
  await page.getByRole('button', { name: 'Scan library' }).click();
  await expect.poll(() => backfills(page)).toBe(before + 1);
  before = await backfills(page);

  await put(withoutLast(SAMPLES, 1));
  await page.getByRole('button', { name: 'Check now' }).click();
  await expect(page.getByText(/^Updated /)).toBeVisible();
  await expect.poll(() => backfills(page)).toBe(before + 1);
});
