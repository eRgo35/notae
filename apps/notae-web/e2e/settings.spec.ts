import { expect, keepTour, test, type Page } from './fixtures';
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

test('the licenses open from Settings and Back returns to it', async ({ page }) => {
  await imported(page);
  await page.getByRole('button', { name: 'Settings' }).click();
  await expect(page.getByText(/^Version \d+\.\d+\.\d+ · Tour$/)).toBeVisible();

  await page.getByRole('button', { name: /^About Notæ/ }).click();
  await page.getByRole('button', { name: 'Open-source licenses' }).click();
  await expect(page.getByRole('heading', { name: 'Open-source licenses' })).toBeVisible();
  await expect(page.locator('pre').first()).toBeVisible();

  await page.goBack();
  await expect(page.getByRole('heading', { name: 'Settings' })).toBeVisible();
});

test('the tour comes once over a new library, and About shows it again', async ({ page }) => {
  await keepTour(page);
  await imported(page);
  const tour = page.getByRole('dialog');
  await expect(tour).toHaveAccessibleName('Your library');
  // What is under the tour takes no clicks, keys or reading.
  await expect(page.locator('.kept')).toHaveAttribute('inert', '');

  await tour.getByRole('button', { name: 'Next' }).click();
  await expect(tour).toHaveAccessibleName('Select several');
  await page.keyboard.press('Escape');
  await expect(tour).toHaveAccessibleName('Your library');
  await tour.getByRole('button', { name: 'Skip' }).click();
  await expect(tour).toBeHidden();
  await expect(page.locator('.kept')).not.toHaveAttribute('inert');

  // Shown once: not again after a reload, even one before the core has stored it (#174).
  await page.reload();
  await expect(page.locator('.groups li')).toHaveCount(12);
  await expect(tour).toBeHidden();

  await page.getByRole('button', { name: 'Settings' }).click();
  await page.getByRole('button', { name: /^About Notæ/ }).click();
  await page.getByRole('button', { name: /^Show the tour/ }).click();
  await expect(tour).toHaveAccessibleName('Your library');
  await expect(page.locator('.groups li')).toHaveCount(12);
});

test('the tour closes on its last card at once, before the core has answered', async ({ page }) => {
  // The core hears of the finished tour only 4 s later.
  await page.addInitScript(() => {
    const real = Worker.prototype.postMessage;
    Worker.prototype.postMessage = function (
      this: Worker,
      ...args: Parameters<Worker['postMessage']>
    ) {
      const m = args[0] as { type?: string; action?: { type?: string } };
      if (m?.type === 'dispatch' && m.action?.type === 'TourFinished') {
        setTimeout(() => real.apply(this, args), 4000);
        return;
      }
      real.apply(this, args);
    } as Worker['postMessage'];
  });
  await keepTour(page);
  await imported(page);
  const tour = page.getByRole('dialog');
  for (let i = 0; i < 3; i++) await tour.getByRole('button', { name: 'Next' }).click();
  // The last card ends the tour with one Done, no Skip and no Next (#189).
  await expect(tour.getByRole('button', { name: 'Next' })).toBeHidden();
  await expect(tour.getByRole('button', { name: 'Skip' })).toBeHidden();
  await tour.getByRole('button', { name: 'Let’s go!' }).click();
  await expect(tour).toBeHidden({ timeout: 1500 });
  await expect(page.locator('.kept')).not.toHaveAttribute('inert');
  // Once the core has it, the tour stays gone.
  await page.waitForTimeout(4500);
  await expect(tour).toBeHidden();
  await page.reload();
  await expect(page.locator('.groups li')).toHaveCount(12);
  await expect(tour).toBeHidden();
});

test('a reload right after Skip keeps the tour finished, though the core never heard of it', async ({
  page,
}) => {
  // A busy Worker: the first page's TourFinished never reaches it before the reload ends that page (#174).
  await page.addInitScript(() => {
    if (sessionStorage.getItem('held') !== null) return;
    sessionStorage.setItem('held', '1');
    const real = Worker.prototype.postMessage;
    Worker.prototype.postMessage = function (
      this: Worker,
      ...args: Parameters<Worker['postMessage']>
    ) {
      const m = args[0] as { type?: string; action?: { type?: string } };
      if (m?.type === 'dispatch' && m.action?.type === 'TourFinished') return;
      real.apply(this, args);
    } as Worker['postMessage'];
  });
  await keepTour(page);
  await imported(page);
  const tour = page.getByRole('dialog');
  await tour.getByRole('button', { name: 'Skip' }).click();
  await expect(tour).toBeHidden();

  await page.reload();
  await expect(page.locator('.groups li')).toHaveCount(12);
  await expect(tour).toBeHidden();
  // The page kept the choice until its core stored it; then a reload finds it in the core.
  await expect.poll(() => page.evaluate(() => localStorage.length)).toBe(0);
  await page.reload();
  await expect(page.locator('.groups li')).toHaveCount(12);
  await expect(tour).toBeHidden();
});

test.describe('on a narrow window', () => {
  test.use({ viewport: { width: 700, height: 900 } });

  test('Escape after a click on a page goes back to the list, then out of Settings', async ({
    page,
  }) => {
    await imported(page);
    // A narrow window has Settings in the ⋮ next to search.
    await page.getByRole('button', { name: 'More options' }).click();
    await page.getByRole('menuitem', { name: 'Settings' }).click();
    await page.getByRole('button', { name: /^Sync/ }).click();
    const back = page.getByRole('button', { name: 'Back to settings' });
    await expect(back).toBeFocused();

    await page.keyboard.press('Escape');
    await expect(back).toBeHidden();
    await expect(page.getByRole('heading', { name: 'Settings' })).toBeVisible();
    await expect(page.getByRole('button', { name: /^Sync/ })).toBeFocused();

    await page.keyboard.press('Escape');
    await expect(page.locator('.groups li')).toHaveCount(12);
  });

  test("the browser's Back on a page goes back to the list, then out of Settings", async ({
    page,
  }) => {
    await imported(page);
    // A narrow window has Settings in the ⋮ next to search.
    await page.getByRole('button', { name: 'More options' }).click();
    await page.getByRole('menuitem', { name: 'Settings' }).click();
    await page.getByRole('button', { name: /^Backup/ }).click();
    await expect(page.getByRole('heading', { name: 'Backup' })).toBeVisible();

    await page.goBack();
    await expect(page.getByRole('heading', { name: 'Backup' })).toBeHidden();
    await expect(page.getByRole('heading', { name: 'Settings' })).toBeVisible();
    await expect(page.getByRole('button', { name: /^Backup/ })).toBeFocused();

    await page.goBack();
    await expect(page.locator('.groups li')).toHaveCount(12);
  });
});

test('the keyboard goes back to the Settings button when Settings closes', async ({ page }) => {
  await imported(page);
  const opener = page.getByRole('navigation').getByRole('button', { name: 'Settings' });
  await opener.focus();
  await page.keyboard.press('Enter');
  await expect(page.getByText(/^Version \d+\.\d+\.\d+ · Tour$/)).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(page.locator('.groups li')).toHaveCount(12);
  await expect(opener).toBeFocused();
});
