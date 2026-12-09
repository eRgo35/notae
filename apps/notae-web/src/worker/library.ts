// The library unpacked from a ZIP: its files go into a new generation folder, and the manifest
// the core's set_library takes describes them (crates/notae-web/src/prepared.rs, Manifest).
import type { Dir } from './dir';
import { keep, readDirectory, readEntry, safePath, ZipError } from './zip';

export type Manifest = { version: 1; dir: string; files: ManifestFile[] };
export type ManifestFile = {
  path: string;
  size: number;
  crc32: number;
  modified_millis: number | null;
  sha256: string | null;
};

/** The room an unpack leaves free for the databases, thumbnails and the next update. */
export const SPARE_BYTES = 50 * 1024 * 1024;

/** The PC sidecar's path in a library (notae-domain's SIDECAR_FILE). */
const SIDECAR_FILE = '.notae/library.json';

const isScore = (path: string) =>
  !path.startsWith('.notae/') && path.toLowerCase().endsWith('.pdf');

async function sha256(bytes: Uint8Array): Promise<string> {
  const digest = new Uint8Array(await crypto.subtle.digest('SHA-256', bytes as BufferSource));
  return Array.from(digest, (b) => b.toString(16).padStart(2, '0')).join('');
}

/**
 * Unpacks the kept entries of `zip` into a new generation folder `g<Date.now()>`, hashing each PDF (crypto.subtle
 * SHA-256) — the manifest for set_library plus the sidecar bytes. The old generation is not touched; on any failure
 * the new folder is removed and a ZipError thrown ('not_zip' | 'no_pdfs' | 'no_space' [free − Σsizes < SPARE_BYTES
 * or QuotaExceededError] | 'unreadable').
 */
export async function unpackZip(
  zip: Blob,
  dir: Dir,
  onProgress?: (done: number, total: number) => void,
): Promise<{ manifest: Manifest; sidecar: Uint8Array | null }> {
  const manifest: Manifest = { version: 1, dir: `g${Date.now()}`, files: [] };
  let sidecar: Uint8Array | null = null;
  try {
    const { entries } = await readDirectory(zip);
    const kept = entries
      .filter((e) => keep(e.name))
      .map((entry) => ({ entry, path: safePath(entry.name) }));
    if (!kept.some(({ path }) => isScore(path))) throw new ZipError('no_pdfs');
    const total = kept.reduce((sum, { entry }) => sum + entry.size, 0);
    if ((await dir.free()) - total < SPARE_BYTES) throw new ZipError('no_space');
    for (const [i, { entry, path }] of kept.entries()) {
      const bytes = await readEntry(zip, entry);
      await dir.write(`${manifest.dir}/${path}`, bytes);
      if (path === SIDECAR_FILE) sidecar = bytes;
      manifest.files.push({
        path,
        size: entry.size,
        crc32: entry.crc,
        modified_millis: entry.time,
        sha256: isScore(path) ? await sha256(bytes) : null,
      });
      onProgress?.(i + 1, kept.length);
    }
  } catch (error) {
    try {
      await dir.remove(manifest.dir); // nothing when no file was written yet
    } catch (cleanup) {
      console.warn('notae: cannot remove', manifest.dir, cleanup); // start-up removes it later
    }
    if (error instanceof ZipError) throw error;
    if (error instanceof DOMException && error.name === 'QuotaExceededError') {
      throw new ZipError('no_space');
    }
    throw new ZipError('unreadable', String(error));
  }
  return { manifest, sidecar };
}
