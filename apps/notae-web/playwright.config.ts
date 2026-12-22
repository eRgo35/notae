import { defineConfig, devices } from '@playwright/test';
import { env } from 'node:process';

const port = 4173;

// scripts/check.sh runs the WebKit tests in a container without pnpm, right after the Chromium and
// Firefox run on the host built dist-e2e/; there it is only served.
const prebuilt = env.NOTAE_E2E_PREBUILT === '1';
const preview = `node_modules/.bin/vite preview --outDir dist-e2e --host 127.0.0.1 --port ${port} --strictPort`;

// perf.spec.ts runs in its own project, devices.spec.ts in the phone and tablet ones.
const desktopIgnore = ['perf.spec.ts', 'devices.spec.ts'];

export default defineConfig({
  testDir: 'e2e',
  // No retries: a flaky test fails the gate, and is a wrong test or a real race (#198). Only sync.spec.ts has one (#246).
  retries: 0,
  // The waits are for a state, not a time: on a slow machine the first load (the WASM module, the import, the tour) takes
  // longer than the default 5 s (#173, #196).
  timeout: 90_000,
  expect: { timeout: 20_000 },
  // No service worker: its precache and cache-first answers would race the tests that reload. pwa.spec.ts allows it.
  use: {
    baseURL: `http://127.0.0.1:${port}`,
    serviceWorkers: 'block',
    // A failed test keeps its trace and a screenshot in test-results/ (#173).
    trace: 'retain-on-first-failure',
    screenshot: 'only-on-failure',
  },
  projects: [
    { name: 'chromium', use: { ...devices['Desktop Chrome'] }, testIgnore: desktopIgnore },
    { name: 'firefox', use: { ...devices['Desktop Firefox'] }, testIgnore: desktopIgnore },
    // WebKit gets a persistent context, which has OPFS (e2e/fixtures.ts).
    { name: 'webkit', use: { ...devices['Desktop Safari'] }, testIgnore: desktopIgnore },
    // A Samsung phone and tablet (portrait, 600-840 wide), with touch and their pixel density.
    { name: 'phone', use: { ...devices['Galaxy S24'] }, testMatch: 'devices.spec.ts' },
    { name: 'tablet', use: { ...devices['Galaxy Tab S9'] }, testMatch: 'devices.spec.ts' },
    // The stutter limits (#166) time long tasks, so they run once the other browsers' tests are done, not
    // beside them on a busy machine.
    {
      name: 'perf',
      // No trace: its snapshots of the page are long tasks too, and not the app's (#197).
      use: { ...devices['Desktop Chrome'], trace: 'off' },
      testMatch: 'perf.spec.ts',
      dependencies: ['chromium', 'firefox'],
    },
  ],
  webServer: [
    {
      // The e2e build: `import.meta.env.MODE` is 'e2e'. Built into dist-e2e/, never into the dist/ that is
      // deployed: it may connect to loopback http.
      command: prebuilt ? preview : `pnpm build --mode e2e --outDir dist-e2e && ${preview}`,
      url: `http://127.0.0.1:${port}`,
    },
    {
      // The library link's server.
      command: 'node scripts/zip-server.mjs',
      url: 'http://127.0.0.1:8787/__log',
    },
    {
      // The sync server, with a database of its own for the run. In the container, which has no cargo, it already
      // runs on the host (scripts/check.sh).
      command:
        'mkdir -p apps/notae-web/test-results && rm -f apps/notae-web/test-results/sync-e2e.sqlite* && ' +
        'exec cargo run -q -p notae-sync-server -- --listen 127.0.0.1:8788 --db apps/notae-web/test-results/sync-e2e.sqlite',
      url: 'http://127.0.0.1:8788/v1/health',
      cwd: '../..',
      reuseExistingServer: prebuilt,
      timeout: 300_000, // the first build
    },
  ],
});
