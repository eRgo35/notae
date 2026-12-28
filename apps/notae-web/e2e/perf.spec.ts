// Guards against the stutter measured in docs/research/2026-12-15-web-stutter.md (#166): on a 1,000-score library the
// everyday actions leave no long task over 200 ms, going back to the library does not rebuild it, and pdf.js is not
// in the first load. Chromium only: it is the browser with `longtask` entries and CPU throttling.
import { writeFileSync } from 'node:fs';
import { makeZip } from '../src/worker/zip-test-helpers';
import type { Locator } from '@playwright/test';
import { expect, test, type Page } from './fixtures';

const SCORES = 1000;

async function bigLibrary(page: Page, path: string): Promise<void> {
  const entries = Array.from({ length: SCORES }, (_, i) => ({
    name: `${i + 1} - Score ${i + 1}.pdf`,
    // Not a whole PDF: listed like any score, but no thumbnail to draw for it in the background.
    data: `%PDF-1.4 Score ${i + 1}`,
  }));
  writeFileSync(path, await makeZip(entries));
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(path);
  await expect(page.locator('.groups li')).toHaveCount(SCORES, { timeout: 120_000 });
}

/**
 * Starts counting long tasks and list items put in the page, from each press on. Before it Playwright looks the button
 * up in the page, and getByRole over a thousand scores is a long task of its own, not the app's (#197).
 */
async function watch(page: Page): Promise<void> {
  await page.evaluate(() => {
    const w = window as unknown as { longest: number; items: number };
    let pressed = Infinity;
    window.addEventListener(
      'pointerdown',
      () => {
        pressed = performance.now();
        w.longest = 0;
        w.items = 0;
      },
      { capture: true },
    );
    new PerformanceObserver((list) => {
      for (const entry of list.getEntries())
        if (entry.startTime + entry.duration > pressed)
          w.longest = Math.max(w.longest, entry.duration);
    }).observe({ type: 'longtask' });
    new MutationObserver((records) => {
      for (const record of records)
        for (const node of record.addedNodes)
          if (node instanceof Element)
            w.items += (node.matches('li') ? 1 : 0) + node.querySelectorAll('li').length;
    }).observe(document.body, { subtree: true, childList: true });
  });
}

const measured = (page: Page) =>
  page.evaluate(() => {
    const w = window as unknown as { longest: number; items: number };
    return { longest: w.longest, items: w.items };
  });

/** Clicks [target] with the mouse alone: once it is found, nothing of Playwright's runs in the page. */
async function press(page: Page, target: Locator): Promise<void> {
  await target.click({ trial: true });
  const box = (await target.boundingBox())!;
  await page.mouse.click(box.x + box.width / 2, box.y + box.height / 2);
}

test.describe('stutter (#166)', () => {
  test.skip(
    ({ browserName }) => browserName !== 'chromium',
    'longtask and CPU throttling are Chromium only',
  );

  test('no_long_task_over_200ms_on_filter_details_settings', async ({ page }, info) => {
    test.setTimeout(240_000);
    await bigLibrary(page, info.outputPath('big.zip'));
    const section = (name: string) =>
      page.getByRole('navigation').getByRole('button', { name: new RegExp(`^${name}`) });
    await watch(page);
    // A mid-range phone: four times slower than this machine.
    const cdp = await page.context().newCDPSession(page);
    await cdp.send('Emulation.setCPUThrottlingRate', { rate: 4 });

    const steps: [string, Locator][] = [
      ['Recent', section('Recent')],
      ['All scores', section('All scores')],
      ['details', page.getByRole('button', { name: /^More actions for/ }).nth(5)],
      ['next score', page.getByRole('button', { name: 'Next score' })],
      [
        'details back',
        page
          .getByRole('region', { name: 'Score details' })
          .getByRole('button', { name: 'Back to library' }),
      ],
      ['Settings', page.getByRole('button', { name: 'Settings', exact: true })],
      ['Settings back', page.getByRole('button', { name: 'Back to library' })],
    ];
    const results: Record<string, { longest: number; items: number }> = {};
    for (const [name, target] of steps) {
      await press(page, target);
      await page.waitForTimeout(600);
      results[name] = await measured(page);
    }
    await cdp.send('Emulation.setCPUThrottlingRate', { rate: 1 });
    console.log('perf (x4)', JSON.stringify(results));
    for (const [name, { longest }] of Object.entries(results))
      expect(longest, `longest task on ${name}`).toBeLessThan(200);
    // Back from Settings the library is the one that was there, not built again.
    expect(results['Settings back']?.items).toBe(0);
  });

  test('pdf.js is not in the first load', async ({ page }) => {
    const scripts: string[] = [];
    page.on('response', async (response) => {
      if (response.request().resourceType() === 'script') scripts.push(await response.text());
    });
    await page.goto('/');
    await expect(page.getByRole('heading', { name: 'Welcome to Notæ' })).toBeVisible();
    // A message only pdf.js has.
    expect(
      scripts.some((text) => text.includes('Worker was destroyed during onPassword callback')),
    ).toBe(false);
  });
});
