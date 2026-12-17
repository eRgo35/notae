import { readFileSync } from 'node:fs';
import { svelte } from '@sveltejs/vite-plugin-svelte';
import { playwright } from '@vitest/browser-playwright';
import type { Plugin } from 'vite';
import { VitePWA } from 'vite-plugin-pwa';
import { defineConfig } from 'vitest/config';
import { workspaceVersion } from './scripts/workspace-version.mjs';

// The version the app shows in Settings: the one the Android app has, from the root Cargo.toml.
const version = workspaceVersion(
  new TextDecoder().decode(
    readFileSync(decodeURIComponent(new URL('../../Cargo.toml', import.meta.url).pathname)),
  ),
);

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

/**
 * A first visit on a slow phone (#177). index.html's splash paints as soon as the page is in: the stylesheet moves
 * below it, where it holds back only what comes after it (the app's script still waits for it). And the core's
 * download starts from the page, not seconds later from the Worker, once the app's script, the tab lock and the
 * Worker's own script are in: an inline script starts it, and src/lib/core/client.ts takes that response, compiles it
 * and sends it to the Worker.
 */
function firstVisit(): Plugin {
  return {
    name: 'notae-first-visit',
    apply: 'build',
    transformIndexHtml: {
      order: 'post',
      async handler(html, { bundle }) {
        const core = Object.keys(bundle ?? {}).find((name) =>
          /\/notae_web_bg-[\w-]+\.wasm$/.test(name),
        );
        const style = /\s*(<link rel="stylesheet"[^>]*>)/.exec(html);
        if (core === undefined || style === null || !html.includes("script-src 'self'"))
          throw new Error('notae-first-visit: no core, stylesheet or script-src');
        // Inline, so the download starts as the page is parsed; CSP lets in exactly this script, by its hash.
        // Not a preload: WebKit does not hand a preload to the page's fetch() and downloads the core twice.
        const script = `window.notaeCore = fetch(${JSON.stringify(`/${core}`)});`;
        const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(script));
        const hash = btoa(String.fromCharCode(...new Uint8Array(digest)));
        return html
          .replace("script-src 'self'", `script-src 'self' 'sha256-${hash}'`)
          .replace('</title>', `</title>\n    <script>${script}</script>`)
          .replace(style[0], '')
          .replace('</body>', `  ${style[1]}\n  </body>`);
      },
    },
  };
}

export default defineConfig(({ mode }) => ({
  plugins: [
    svelte(),
    testConnectSrc(mode),
    firstVisit(),
    // Installable, and offline from the precache alone: no runtime caching, so the service worker
    // never touches the library link's requests (cross-origin) or anything not built into the app.
    // src/ui/UpdatePrompt.svelte registers it and asks before a new version takes over.
    VitePWA({
      registerType: 'prompt',
      manifest: {
        name: 'Notae',
        short_name: 'Notae',
        start_url: '/',
        scope: '/',
        display: 'standalone',
        // look.css: --bg (light).
        background_color: '#f6f7f9',
        theme_color: '#f6f7f9',
        icons: [
          { src: '/icons/icon-512.png', sizes: '512x512', type: 'image/png', purpose: 'any' },
        ],
      },
      workbox: {
        // mjs: pdf.js's worker (src/lib/pdf.ts), without which no score opens offline. txt: the
        // license notices, which navigateFallback would otherwise answer with index.html.
        globPatterns: ['**/*.{js,mjs,css,html,wasm,png,svg,bcmap,pfb,ttf,json,txt}'],
        maximumFileSizeToCacheInBytes: 4 * 1024 * 1024,
        navigateFallback: '/index.html',
        runtimeCaching: [],
      },
    }),
  ],
  define: { __NOTAE_VERSION__: JSON.stringify(version) },
  // The core's Worker is an ES module (src/lib/core/client.ts starts it with type: 'module').
  worker: { format: 'es' },
  test: {
    include: ['src/**/*.test.ts', 'scripts/**/*.test.ts'],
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
