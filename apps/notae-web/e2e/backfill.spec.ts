import { expect, test, type Page } from '@playwright/test';
import { SAMPLES_PATH } from './samples';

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
  await page.locator('input[type=file]').setInputFiles(SAMPLES_PATH);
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
  await page.locator('input[type=file]').setInputFiles(SAMPLES_PATH);
  await expect(page.getByRole('listitem')).toHaveCount(12);

  await page.keyboard.press('ControlOrMeta+k');
  // Only in the second verse of Veni Emmanuel, below the music.
  await page.getByRole('searchbox').fill('sapientia');
  await expect(page.getByRole('listitem')).toHaveCount(1, { timeout: 20_000 });
  await expect(page.getByRole('listitem')).toContainText('Veni');
});
