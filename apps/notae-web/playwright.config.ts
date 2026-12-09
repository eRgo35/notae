import { defineConfig, devices } from '@playwright/test';

const port = 4173;

export default defineConfig({
  testDir: 'e2e',
  // No service worker: its precache and cache-first answers would race the tests that reload. pwa.spec.ts allows it.
  use: { baseURL: `http://127.0.0.1:${port}`, serviceWorkers: 'block' },
  projects: [
    { name: 'chromium', use: { ...devices['Desktop Chrome'] } },
    { name: 'firefox', use: { ...devices['Desktop Firefox'] } },
    { name: 'webkit', use: { ...devices['Desktop Safari'] } },
  ],
  webServer: [
    {
      // The e2e build: `import.meta.env.MODE` is 'e2e'. Built into dist-e2e/, never into the dist/ that is
      // deployed: it sends the key to 127.0.0.1 and may connect to loopback http.
      command: `pnpm build --mode e2e --outDir dist-e2e && pnpm preview --outDir dist-e2e --host 127.0.0.1 --port ${port} --strictPort`,
      url: `http://127.0.0.1:${port}`,
      env: { VITE_NOTAE_KEY: 'e2e-key' }, // not a secret: test builds only
    },
    {
      // The library link's server; it wants the e2e build's key, as files.c2yz.com wants the real one.
      command: 'node scripts/zip-server.mjs',
      url: 'http://127.0.0.1:8787/__log',
      env: { REQUIRE_KEY: 'e2e-key' },
    },
  ],
});
