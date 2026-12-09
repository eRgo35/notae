import { svelte } from '@sveltejs/vite-plugin-svelte';
import { playwright } from '@vitest/browser-playwright';
import type { Plugin } from 'vite';
import { defineConfig } from 'vitest/config';

/** Test builds (modes 'test' and 'e2e') may also reach the ZIP test server on loopback http. */
function testConnectSrc(mode: string): Plugin {
  return {
    name: 'notae-test-connect-src',
    transformIndexHtml(html) {
      if (mode !== 'test' && mode !== 'e2e') return html;
      return html.replace(
        "connect-src 'self' https:",
        "connect-src 'self' https: http://127.0.0.1:* http://localhost:*",
      );
    },
  };
}

export default defineConfig(({ mode }) => ({
  plugins: [svelte(), testConnectSrc(mode)],
  // The core's Worker is an ES module (src/lib/core/client.ts starts it with type: 'module').
  worker: { format: 'es' },
  test: {
    include: ['src/**/*.test.ts'],
    // The ZIP server the link tests download from (scripts/zip-server.mjs), on port 8787.
    globalSetup: ['scripts/zip-server.mjs'],
    env: { VITE_NOTAE_KEY: 'test-key' }, // not a secret: test builds only
    browser: {
      enabled: true,
      provider: playwright(),
      headless: true,
      instances: [{ browser: 'chromium' }],
    },
  },
}));
