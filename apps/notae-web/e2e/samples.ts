// The sample library the e2e tests import, smaller versions of it, and packages with library data.
import { readFileSync } from 'node:fs';
import { sha256 } from '../src/worker/library';
import type { TestEntry } from '../src/worker/zip-test-helpers';

export const SAMPLES_PATH = '../../docs/store/notae-samples.zip';
export const SAMPLES = readFileSync(SAMPLES_PATH);

/**
 * [zip] without its last [count] entries: the bytes before them, the rest of the central directory and a new end
 * record. The samples have no comment and no data descriptors.
 */
export function withoutLast(zip: Uint8Array, count: number): Uint8Array {
  const v = new DataView(zip.buffer, zip.byteOffset, zip.byteLength);
  const end = zip.length - 22;
  const entries = v.getUint16(end + 10, true);
  const kept = entries - count;
  let dataEnd = v.getUint32(end + 16, true);
  let at = dataEnd;
  let cdEnd = at;
  for (let i = 0; i < entries; i++) {
    const length =
      46 + v.getUint16(at + 28, true) + v.getUint16(at + 30, true) + v.getUint16(at + 32, true);
    if (i === kept) dataEnd = v.getUint32(at + 42, true);
    at += length;
    if (i < kept) cdEnd = at;
  }
  const cd = zip.subarray(v.getUint32(end + 16, true), cdEnd);
  const out = new Uint8Array(dataEnd + cd.length + 22);
  out.set(zip.subarray(0, dataEnd));
  out.set(cd, dataEnd);
  const record = new DataView(out.buffer, dataEnd + cd.length);
  record.setUint32(0, 0x06054b50, true);
  record.setUint16(8, kept, true);
  record.setUint16(10, kept, true);
  record.setUint32(12, cd.length, true);
  record.setUint32(16, dataEnd, true);
  return out;
}

/** What an `.ntz` without library data says after its import. */
export const NO_LIBRARY_DATA =
  'Notae found no library data in this package, so titles and numbers come from the file names.';

/** A score and what its entry in the library data says besides its path, size and hash. */
export type PackageScore = { name: string; data: Uint8Array; entry?: Record<string, unknown> };

/** [scores] and the `.notae/library.json` that describes them, as `notae build` writes it, with [layout]. */
export async function withLibraryData(
  scores: PackageScore[],
  layout?: Record<string, unknown>,
): Promise<TestEntry[]> {
  const entries = await Promise.all(
    scores.map(async ({ name, data, entry }) => ({
      path: name,
      size: data.length,
      sha256: await sha256(data),
      ...entry,
    })),
  );
  const library = { version: 1, generator: 'e2e', scores: entries, layout };
  return [
    ...scores.map(({ name, data }) => ({ name, data })),
    { name: '.notae/library.json', data: JSON.stringify(library) },
  ];
}
