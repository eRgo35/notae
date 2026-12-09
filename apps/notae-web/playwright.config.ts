import { defineConfig, devices } from '@playwright/test';

const port = 4173;

export default defineConfig({
  testDir: 'e2e',
  use: { baseURL: `http://127.0.0.1:${port}` },
  projects: [
    { name: 'chromium', use: { ...devices['Desktop Chrome'] } },
    { name: 'firefox', use: { ...devices['Desktop Firefox'] } },
    { name: 'webkit', use: { ...devices['Desktop Safari'] } },
  ],
  webServer: [
    {
      // The e2e build: `import.meta.env.MODE` is 'e2e'.
      command: `pnpm build --mode e2e && pnpm preview --host 127.0.0.1 --port ${port} --strictPort`,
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
