// Sync between two browsers through apps/notae-sync-server, which playwright.config.ts starts on port 8788.
import { expect, test, type Page, tourSkipped } from './fixtures';
import { SAMPLES_PATH } from './samples';

const SERVER = 'http://127.0.0.1:8788';
/** A valid code whose chain no test makes: the all-zero seed. */
const OTHER_CODE = `${'abandon '.repeat(23)}art`;

async function imported(page: Page): Promise<void> {
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
  // The scan's end, not its first "0 scores": on a busy machine it takes more than expect's 5 s (#167).
  // Not the Finished message: it goes by itself, on a slow machine while the tour is still over it.
  await expect(page.locator('.groups li')).toHaveCount(12, { timeout: 30_000 });
  await tourSkipped(page);
}

const section = (page: Page, name: string) =>
  page.getByRole('navigation').getByRole('button', { name: new RegExp(`^${name}`) });

const card = (page: Page) => page.getByRole('region', { name: 'Sync', exact: true });
const button = (page: Page, name: string) => card(page).getByRole('button', { name, exact: true });

async function openSettings(page: Page): Promise<void> {
  await page.getByRole('button', { name: 'Settings' }).click();
  await page.getByRole('button', { name: /^Sync/ }).click();
  await expect(card(page)).toBeVisible();
}

async function closeSettings(page: Page): Promise<void> {
  await page.getByRole('button', { name: 'Back to library' }).click();
  await expect(card(page)).toBeHidden();
}

const synced = (page: Page) => expect(card(page).getByRole('status')).toHaveText(/^Last synced/);

/** Starts a chain in [page], in Settings, and returns its words. */
async function create(page: Page): Promise<string> {
  await card(page).getByLabel('Server address').fill(SERVER);
  await button(page, 'Create code').click();
  await synced(page);
  await button(page, 'Your code').click();
  const words = await card(page).locator('.code').innerText();
  expect(words.split(' ')).toHaveLength(24);
  return words;
}

async function join(page: Page, words: string): Promise<void> {
  await card(page).getByLabel('Server address').fill(SERVER);
  await card(page).getByLabel('Code words').fill(words);
  await button(page, 'Join').click();
}

/** Sync now, and waits until the server answered: "Last synced" may already be on show. */
async function syncNow(page: Page): Promise<void> {
  const answered = page.waitForResponse((response) => response.url().startsWith(SERVER));
  await button(page, 'Sync now').click();
  await answered;
  await synced(page);
}

async function favorite(page: Page, title: RegExp): Promise<void> {
  await page.getByRole('button', { name: title }).click();
  const details = page.getByRole('region', { name: 'Score details' });
  await details.getByRole('button', { name: 'Add to favorites' }).click();
  await expect(details.getByRole('button', { name: 'Remove from favorites' })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(details).toBeHidden();
}

test('two_contexts_converge', async ({ page: a, otherContext }) => {
  // What the Worker tells A's page: the secret must not be in it.
  await a.addInitScript(() => {
    const told: string[] = [];
    Object.assign(window, { told });
    const descriptor = Object.getOwnPropertyDescriptor(Worker.prototype, 'onmessage')!;
    Object.defineProperty(Worker.prototype, 'onmessage', {
      ...descriptor,
      set(this: Worker, listener: (event: MessageEvent) => void) {
        descriptor.set!.call(this, (event: MessageEvent) => {
          told.push(JSON.stringify(event.data));
          listener.call(this, event);
        });
      },
    });
  });
  const b = await otherContext.newPage();
  await imported(a);
  await imported(b);

  await openSettings(a);
  const words = await create(a);
  await openSettings(b);
  await join(b, words);
  await synced(b);

  await closeSettings(a);
  await favorite(a, /^More actions for Gaudete/);
  await openSettings(a);
  await syncNow(a);
  await syncNow(b);
  await closeSettings(b);
  await section(b, 'Favorites').click();
  await expect(b.locator('.groups li')).toHaveCount(1);
  await expect(b.locator('.groups li')).toContainText('Gaudete');

  await b.getByRole('button', { name: /^More actions for Gaudete/ }).click();
  await b.getByRole('button', { name: 'Add score note' }).click();
  await b.getByRole('dialog').getByLabel('Note').fill('slower at the end');
  await b.getByRole('dialog').getByRole('button', { name: 'Save note' }).click();
  await expect(b.getByText('slower at the end')).toBeVisible();
  await expect(b.getByRole('dialog')).toBeHidden();
  await b.keyboard.press('Escape');
  await openSettings(b);
  await syncNow(b);
  await syncNow(a);
  await closeSettings(a);
  await section(a, 'Favorites').click();
  await a.getByRole('button', { name: /^More actions for Gaudete/ }).click();
  await expect(a.getByRole('region', { name: 'Score details' })).toContainText('slower at the end');

  const told = await a.evaluate(() => (window as unknown as { told: string[] }).told);
  expect(told.some((message) => message.includes('"syncWords"'))).toBe(true);
  expect(told.filter((message) => /StoreSyncSecret|seed_?hex/i.test(message))).toEqual([]);

  await a.keyboard.press('Escape');

  // The kept secret turns sync back on after a restart.
  await a.reload();
  await openSettings(a);
  await synced(a);
  await expect(card(a)).toContainText(SERVER);
});

test('a_scanned_code_joins_once_confirmed', async ({ page: a, otherContext }) => {
  const b = await otherContext.newPage();
  await imported(a);
  await imported(b);
  await openSettings(a);
  await create(a);
  await button(a, 'Show QR code').click();
  const picture = await card(a)
    .locator('canvas')
    .evaluate((canvas) => (canvas as HTMLCanvasElement).toDataURL());

  // B's camera sees A's screen. The picture stands in for the video: in headless WebKit about 1 in 40 canvas streams
  // (captureStream) never shows a frame in its video, whatever the page does (#246).
  await b.evaluate(async (url) => {
    const image = new Image();
    image.src = url;
    await image.decode();
    const canvas = document.createElement('canvas');
    canvas.width = 640;
    canvas.height = 480;
    const context = canvas.getContext('2d')!;
    context.fillStyle = '#999999';
    context.fillRect(0, 0, 640, 480);
    context.drawImage(image, 140, 60, 360, 360);
    // On the prototype: WebKit may collect navigator.mediaDevices' wrapper, and a property set on it goes too (#175).
    MediaDevices.prototype.getUserMedia = async () => new MediaStream();
    Object.defineProperties(HTMLVideoElement.prototype, {
      play: { value: async () => {} },
      videoWidth: { value: 640 },
      videoHeight: { value: 480 },
    });
    const drawImage = CanvasRenderingContext2D.prototype.drawImage as (...args: unknown[]) => void;
    CanvasRenderingContext2D.prototype.drawImage = function (source: unknown, ...at: unknown[]) {
      drawImage.call(this, source instanceof HTMLVideoElement ? canvas : source, ...at);
    };
  }, picture);
  await openSettings(b);
  await button(b, 'Scan QR code').click();
  const dialog = b.getByRole('dialog', { name: 'Join sync on this server?' });
  await expect(dialog).toContainText(SERVER);
  await expect(button(b, 'Create code')).toBeAttached(); // still off
  await dialog.getByRole('button', { name: 'Join' }).click();
  await synced(b);
});

test('wrong_code_shows_no_chain', async ({ page }) => {
  await imported(page);
  await openSettings(page);
  await join(page, OTHER_CODE);
  await expect(card(page).getByRole('alert')).toHaveText(
    'No sync data for this code on this server',
  );
  await expect(button(page, 'Create code')).toBeVisible();
  await expect(card(page).getByLabel('Code words')).toHaveValue('');
  await page.reload();
  await openSettings(page);
  await expect(button(page, 'Create code')).toBeVisible();
});

test('delete_on_server_turns_the_other_off', async ({ page: a, otherContext }) => {
  const b = await otherContext.newPage();
  await imported(a);
  await imported(b);
  await favorite(b, /^More actions for Gaudete/);
  await openSettings(a);
  const words = await create(a);
  await openSettings(b);
  await join(b, words);
  await synced(b);

  await button(a, 'Delete data on the server').click();
  await a.getByRole('dialog').getByRole('button', { name: 'Delete', exact: true }).click();
  await expect(button(a, 'Create code')).toBeVisible();

  await button(b, 'Sync now').click();
  await expect(card(b).getByRole('alert')).toHaveText('Sync data was deleted from the server');
  await expect(button(b, 'Create code')).toBeVisible();
  await closeSettings(b);
  await expect(section(b, 'Favorites')).toContainText('1');
});

test('a_local_change_syncs_by_itself', async ({ page }) => {
  await imported(page);
  await openSettings(page);
  await create(page);
  await closeSettings(page);
  const pushed = page.waitForRequest(
    (request) => request.url().startsWith(SERVER) && request.method() === 'POST',
  );
  await favorite(page, /^More actions for Gaudete/);
  await pushed;
});

/** The chains the requests to the server in [urls] name. */
const chains = (urls: string[]) =>
  new Set(urls.flatMap((url) => /\/v1\/chains\/([0-9a-f]+)/.exec(url)?.[1] ?? []));

test('two_quick_creates_make_one_chain', async ({ page }) => {
  const requests: string[] = [];
  page.on('request', (request) => requests.push(request.url()));
  await imported(page);
  await openSettings(page);
  await card(page).getByLabel('Server address').fill(SERVER);
  await button(page, 'Create code').evaluate((create: HTMLElement) => {
    create.click();
    create.click();
  });
  await synced(page);
  await page.waitForTimeout(500);
  expect(chains(requests).size).toBe(1);
});

test('turning_off_lets_go_of_a_silent_server', async ({ page }) => {
  await imported(page);
  await openSettings(page);
  await create(page);
  let silent = true;
  await page.context().route(`${SERVER}/**`, async (route) => {
    // The first request is never answered.
    if (!silent) await route.continue();
    silent = false;
  });
  await button(page, 'Sync now').click();
  await expect(card(page).getByRole('status')).toHaveText('Syncing…');
  await button(page, 'Turn off sync').click();
  await button(page, 'Create code').click();
  await synced(page);
});

test('no_request_while_off', async ({ page }) => {
  const requests: string[] = [];
  page.on('request', (request) => requests.push(request.url()));
  await imported(page);
  await favorite(page, /^More actions for Gaudete/);
  await openSettings(page);
  // Refused at once: nothing is sent either.
  await card(page).getByLabel('Server address').fill('http://sync.example.com');
  await button(page, 'Create code').click();
  await expect(card(page).getByRole('alert')).toHaveText(
    'Enter an address that starts with https://',
  );
  await page.waitForTimeout(6000); // past the 5 s a change waits
  expect(requests.filter((url) => new URL(url).port === '8788')).toEqual([]);
  expect(requests.filter((url) => url.includes('sync.example.com'))).toEqual([]);
});
