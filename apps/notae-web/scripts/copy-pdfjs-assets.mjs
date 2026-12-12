// Copies pdf.js's standard fonts, cMaps and wasm decoders into public/pdfjs/, where the app loads
// them from its own origin (src/lib/pdf.ts). Run before dev, build and test.
import { cpSync, rmSync } from 'node:fs';

const from = new URL('../node_modules/pdfjs-dist/', import.meta.url);
const to = new URL('../public/pdfjs/', import.meta.url);

rmSync(to, { recursive: true, force: true });
for (const folder of ['standard_fonts', 'cmaps', 'wasm']) {
  cpSync(new URL(`${folder}/`, from), new URL(`${folder}/`, to), { recursive: true });
}
