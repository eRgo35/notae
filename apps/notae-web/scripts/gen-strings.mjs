// Writes src/lib/strings.gen.ts from the Android strings.xml files and the web-only ones in
// strings/. Run by the `strings` package script before dev, build, typecheck and test.
import { readFileSync, writeFileSync } from 'node:fs';
import { parseStringsXml, renderModule } from './strings-core.mjs';

const app = new URL('../', import.meta.url);
const android = new URL('../notae-android/app/src/main/res/', app);
const read = (/** @type {URL} */ base, /** @type {string} */ folder) =>
  parseStringsXml(readFileSync(new URL(`${folder}/strings.xml`, base), 'utf8'));
const web = new URL('strings/', app);

const module = renderModule(
  [read(android, 'values'), read(web, 'values')],
  [read(android, 'values-pl'), read(web, 'values-pl')],
);
writeFileSync(new URL('src/lib/strings.gen.ts', app), module);
