// Writes public/third-party-licenses.txt, the license notices the Library sheet links to: Notae's
// license, the Rust crates in the wasm module and SQLite (rust-licenses.txt, which cargo-about
// writes; see docs/engineering-standards.md), then the license file of each npm package the build
// bundles. Run before build.
import { existsSync, readdirSync, readFileSync, realpathSync, writeFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const app = new URL('../', import.meta.url);

// The npm packages whose code is in dist/, each with the package it is resolved from when it is
// not the app's own dependency (pnpm keeps a dependency's dependencies out of the app's
// node_modules). The list is what the build's source maps name (`vite build --sourcemap`); the
// service worker's workbox modules come in through vite-plugin-pwa. Change it when a bundled
// package is added or removed.
const BUNDLED = [
  ['pdfjs-dist'],
  ['vite-plugin-pwa'],
  ['svelte'],
  ['clsx', 'svelte'],
  ['workbox-window'],
  ['workbox-core', 'workbox-window'],
  ['workbox-precaching', 'vite-plugin-pwa'],
  ['workbox-routing', 'vite-plugin-pwa'],
  ['workbox-strategies', 'vite-plugin-pwa'],
];

// pdf.js's fonts, cMaps and wasm decoders, served from /pdfjs/ (scripts/copy-pdfjs-assets.mjs),
// carry their own licenses.
const PDFJS_ASSETS = ['standard_fonts', 'cmaps', 'wasm'];

const RULE = '='.repeat(72);
const LINE = '-'.repeat(72);

/**
 * The folder of package [name] as code in [from] finds it: [from] is a folder, or a package name
 * resolved from the app. Not require.resolve: a package's exports may leave out package.json.
 */
function packageDir(name, from = fileURLToPath(app)) {
  const folder = from.startsWith('/') ? from : packageDir(from);
  for (const base of createRequire(join(folder, 'package.json')).resolve.paths(name) ?? []) {
    if (existsSync(join(base, name, 'package.json'))) return realpathSync(join(base, name));
  }
  throw new Error(`cannot find ${name} from ${folder}`);
}

/** The license files directly in [dir], sorted. */
const licenseFiles = (dir) =>
  readdirSync(dir)
    .filter((file) => /^(licen[cs]e|copying)/i.test(file))
    .sort();

const sections = [readFileSync(new URL('rust-licenses.txt', app), 'utf8').trimEnd()];
sections.push(
  `\n\nJavaScript libraries\n${RULE}\n\nThe browser code of Notae includes these npm packages:`,
);
for (const [name, from] of BUNDLED) {
  const dir = packageDir(name, from);
  const pkg = JSON.parse(readFileSync(`${dir}/package.json`, 'utf8'));
  const files = licenseFiles(dir);
  if (files.length === 0) throw new Error(`${name} has no license file`);
  const texts = files.map((file) => readFileSync(`${dir}/${file}`, 'utf8').trimEnd());
  if (name === 'pdfjs-dist') {
    for (const folder of PDFJS_ASSETS) {
      for (const file of licenseFiles(`${dir}/${folder}`)) {
        texts.push(
          `/pdfjs/${folder}/${file}:\n\n${readFileSync(`${dir}/${folder}/${file}`, 'utf8').trimEnd()}`,
        );
      }
    }
  }
  sections.push(`\n${LINE}\n${name} ${pkg.version} (${pkg.license})\n\n${texts.join(`\n\n`)}`);
}

writeFileSync(new URL('public/third-party-licenses.txt', app), `${sections.join('\n')}\n`);
