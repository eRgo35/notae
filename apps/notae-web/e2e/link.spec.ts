import { expect, test, type Page } from '@playwright/test';
import { SAMPLES, withoutLast } from './samples';

// scripts/zip-server.mjs, started by playwright.config.ts; it wants the e2e build's key.
const SERVER = 'http://127.0.0.1:8787';

type Logged = { host: string; path: string; key: boolean };

const put = async (name: string, bytes: Uint8Array) => {
  const response = await fetch(`${SERVER}/__zip/${name}`, {
    method: 'PUT',
    body: bytes as BlobPart,
  });
  expect(response.status).toBe(204);
};

/** Downloads [name] from the server as the library, kept up to date. */
async function download(page: Page, name: string): Promise<void> {
  await page.goto('/');
  await page.getByLabel('Paste the link to the ZIP').fill(`${SERVER}/${name}`);
  await expect(page.getByRole('switch', { name: 'Keep up to date' })).toBeChecked();
  await page.getByRole('button', { name: 'Download' }).click();
  await expect(page.getByRole('listitem')).toHaveCount(12);
}

test('a typed link downloads the library and keeps it up to date', async ({ page }, info) => {
  // Each browser and each repeat (--repeat-each) has its own file: they run at the same time.
  const name = `${info.project.name}-${info.repeatEachIndex}-kept.zip`;
  await put(name, SAMPLES);
  await download(page, name);

  await put(name, withoutLast(SAMPLES, 1));
  await page.getByRole('button', { name: 'Library' }).click();
  await expect(page.getByText(`Kept up to date from ${SERVER}/${name}`)).toBeVisible();
  await page.getByRole('button', { name: 'Check now' }).click();
  await expect(page.getByText(/^Updated /)).toBeVisible();
  await page.getByRole('button', { name: 'Close' }).click();
  await expect(page.getByRole('listitem')).toHaveCount(11);

  const log = (await (await fetch(`${SERVER}/__log`)).json()) as Logged[];
  const mine = log.filter((r) => r.path === `/${name}`);
  expect(mine.length).toBeGreaterThanOrEqual(2);
  expect(mine.every((r) => r.key)).toBe(true);
});

test('an update waits while a score is open', async ({ page }, info) => {
  const name = `${info.project.name}-${info.repeatEachIndex}-waits.zip`;
  await put(name, SAMPLES);
  await download(page, name);

  await put(name, withoutLast(SAMPLES, 2));
  await page.getByRole('listitem').first().getByRole('button').click();
  await page.getByRole('button', { name: 'Open score' }).click();
  await expect(page.getByRole('listitem')).toHaveCount(0);
  await page.getByRole('button', { name: 'Library' }).click();
  await page.getByRole('button', { name: 'Check now' }).click();
  await expect(
    page.getByText('New scores are ready. They come in when you close the score.'),
  ).toBeVisible();
  await page.getByRole('dialog').getByRole('button', { name: 'Close' }).click();
  await page.getByRole('button', { name: 'Back' }).click(); // the score
  await expect(page.getByRole('listitem')).toHaveCount(10);
});

test('a link to a page, not a ZIP, offers the browser', async ({ page }, info) => {
  const name = `${info.project.name}-${info.repeatEachIndex}-page.html`;
  await put(name, new TextEncoder().encode('<!doctype html><title>Shared file</title>'));
  await page.goto('/');
  await page.getByLabel('Paste the link to the ZIP').fill(`${SERVER}/${name}`);
  await page.getByRole('button', { name: 'Download' }).click();
  await expect(
    page.getByText('This link does not lead to a ZIP file.', { exact: false }),
  ).toBeVisible();
  await expect(page.getByRole('button', { name: 'Open in browser' })).toBeVisible();
});

test('a link the server refuses offers to try again', async ({ page }) => {
  await page.goto('/');
  await page.getByLabel('Paste the link to the ZIP').fill(`${SERVER}/missing.zip`);
  await page.getByRole('button', { name: 'Download' }).click();
  await expect(
    page.getByText('The server did not send the ZIP. Check the link and try again.'),
  ).toBeVisible();
  await page.getByRole('button', { name: 'Try again' }).click();
  await expect(
    page.getByText('The server did not send the ZIP. Check the link and try again.'),
  ).toBeVisible();
  await page.getByRole('button', { name: 'Close' }).click();
  await expect(page.getByRole('button', { name: 'Choose ZIP file' })).toBeVisible();
});

test('a link that fails to download keeps the saved link', async ({ page }, info) => {
  const name = `${info.project.name}-${info.repeatEachIndex}-stays.zip`;
  await put(name, SAMPLES);
  await download(page, name);

  await page.getByRole('button', { name: 'Library' }).click();
  await page.getByLabel('Paste the link to the ZIP').fill(`${SERVER}/missing.zip`);
  await page.getByRole('button', { name: 'Download' }).click();
  await expect(
    page.getByText('The server did not send the ZIP. Check the link and try again.'),
  ).toBeVisible();
  await page.getByRole('button', { name: 'Close' }).click();
  await page.reload();
  await expect(page.getByRole('listitem')).toHaveCount(12);
  await page.getByRole('button', { name: 'Library' }).click();
  await expect(page.getByText(`Kept up to date from ${SERVER}/${name}`)).toBeVisible();
});

test('a link downloaded without updates forgets the saved link', async ({ page }, info) => {
  const name = `${info.project.name}-${info.repeatEachIndex}-forgets.zip`;
  const other = `${info.project.name}-${info.repeatEachIndex}-once.zip`;
  await put(name, SAMPLES);
  await put(other, withoutLast(SAMPLES, 1));
  await download(page, name);

  await page.getByRole('button', { name: 'Library' }).click();
  await page.getByLabel('Paste the link to the ZIP').fill(`${SERVER}/${other}`);
  await page.getByRole('switch', { name: 'Keep up to date' }).click();
  await page.getByRole('button', { name: 'Download' }).click();
  await expect(page.getByRole('listitem')).toHaveCount(11);
  await page.reload();
  await page.getByRole('button', { name: 'Library' }).click();
  await expect(page.getByRole('button', { name: 'Check now' })).toBeHidden();
  await expect(page.getByText(/^Kept up to date from /)).toBeHidden();
});
