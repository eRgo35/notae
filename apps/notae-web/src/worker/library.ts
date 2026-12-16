// The library unpacked from a ZIP: its files go into a new generation folder, and the manifest
// the core's set_library takes describes them (crates/notae-web/src/prepared.rs, Manifest).
import type { Dir } from './dir';
import type { Download } from './link';
import { crc32, keep, readDirectory, readEntry, safePath, ZipError } from './zip';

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
export const SIDECAR_FILE = '.notae/library.json';

/** Whether [name] is a generation folder's name, `g<millis>`, as a manifest's dir must be before anything is removed. */
export const isGeneration = (name: string) => /^g\d+$/.test(name);

/**
 * The generation folders among [names] that are certainly left over, beside the generation [keep] the core has on
 * record: every other one. With nothing on record (never written, or lost) the newest stays, as it may be the library
 * itself; a [keep] that names no generation (a damaged record) leaves them all.
 */
export function staleGenerations(names: string[], keep: string | null): string[] {
  const generations = names.filter(isGeneration);
  if (keep !== null) return isGeneration(keep) ? generations.filter((name) => name !== keep) : [];
  const newest = generations.reduce<string | null>(
    (best, name) => (best === null || Number(name.slice(1)) > Number(best.slice(1)) ? name : best),
    null,
  );
  return generations.filter((name) => name !== newest);
}

const isScore = (path: string) =>
  !path.startsWith('.notae/') && path.toLowerCase().endsWith('.pdf');

/**
 * ZipLibrary.kt `sidecarWarning`: whether a library that came without a [sidecar] was a Notae package (`.ntz`) by any
 * of its file's [names]. A plain ZIP needs no library data.
 */
export const lacksLibraryData = (names: string[], sidecar: Uint8Array | null) =>
  sidecar === null && names.some((name) => /\.ntz$/i.test(name));

/** The lowercase hex SHA-256 of [bytes]. */
export async function sha256(bytes: Uint8Array): Promise<string> {
  const digest = new Uint8Array(await crypto.subtle.digest('SHA-256', bytes as BufferSource));
  return Array.from(digest, (b) => b.toString(16).padStart(2, '0')).join('');
}

/** A file to put in a new generation: its path inside the library, and how to read it. */
export type Source = {
  path: string;
  size: number;
  time: number;
  /** The CRC-32 when known (a ZIP's entry has it); computed from the bytes when absent. */
  crc?: number;
  read(): Promise<Uint8Array>;
};

/**
 * Unpacks the kept entries of `zip` into a new generation folder, see unpackSources.
 */
export async function unpackZip(
  zip: Blob,
  dir: Dir,
  onProgress?: (done: number, total: number) => void,
): Promise<{ manifest: Manifest; sidecar: Uint8Array | null }> {
  const sources = async (): Promise<Source[]> => {
    const { entries } = await readDirectory(zip);
    return entries
      .filter((e) => keep(e.name))
      .map((entry) => ({
        path: safePath(entry.name),
        size: entry.size,
        time: entry.time,
        crc: entry.crc,
        read: () => readEntry(zip, entry),
      }));
  };
  return unpackSources(sources, dir, onProgress);
}

/**
 * Writes [sources] into a new generation folder `g<Date.now()>`, hashing each PDF (crypto.subtle SHA-256) — the
 * manifest for set_library plus the sidecar bytes. [sources] may be a function, so that listing them is covered by the
 * same error handling. The old generation is not touched; on any failure the new folder is removed and a ZipError
 * thrown ('not_zip' | 'no_pdfs' | 'no_space' [free − Σsizes < SPARE_BYTES or QuotaExceededError] | 'unreadable').
 */
export async function unpackSources(
  sources: Source[] | (() => Promise<Source[]>),
  dir: Dir,
  onProgress?: (done: number, total: number) => void,
): Promise<{ manifest: Manifest; sidecar: Uint8Array | null }> {
  const manifest: Manifest = { version: 1, dir: `g${Date.now()}`, files: [] };
  let sidecar: Uint8Array | null = null;
  const timedSha256 = async (bytes: Uint8Array) => {
    const t = performance.now();
    const hash = await sha256(bytes);
    hashMs += performance.now() - t;
    return hash;
  };
  const unpackStart = performance.now();
  let hashMs = 0;
  try {
    const kept = typeof sources === 'function' ? await sources() : sources;
    if (!kept.some(({ path }) => isScore(path))) throw new ZipError('no_pdfs');
    const total = kept.reduce((sum, { size }) => sum + size, 0);
    if ((await dir.free()) - total < SPARE_BYTES) throw new ZipError('no_space');
    for (const [i, source] of kept.entries()) {
      const { path } = source;
      const bytes = await source.read();
      await dir.write(`${manifest.dir}/${path}`, bytes);
      if (path === SIDECAR_FILE) sidecar = bytes;
      manifest.files.push({
        path,
        size: source.size,
        crc32: source.crc ?? crc32(bytes),
        modified_millis: source.time,
        sha256: isScore(path) ? await timedSha256(bytes) : null,
      });
      onProgress?.(i + 1, kept.length);
    }
    performance.measure('notae:unpack', { start: unpackStart });
    performance.measure('notae:hash', { start: 0, duration: hashMs });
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

/** The files of the folder [folder], recursively, as sources: the ones a ZIP of it would keep, by `/` paths. */
export async function folderSources(folder: FileSystemDirectoryHandle): Promise<Source[]> {
  const sources: Source[] = [];
  const walk = async (handle: FileSystemDirectoryHandle, prefix: string): Promise<void> => {
    for await (const [name, child] of handle.entries()) {
      const path = `${prefix}${name}`;
      if (child.kind === 'directory') {
        // Hidden directories (the root's .notae aside) and a root __MACOSX hold nothing keep() accepts: not walked.
        if (name.startsWith('.') && name !== '.notae') continue;
        if (prefix === '' && name === '__MACOSX') continue;
        await walk(child as FileSystemDirectoryHandle, `${path}/`);
      } else if (keep(path)) {
        const file = await (child as FileSystemFileHandle).getFile();
        sources.push({
          path: safePath(path),
          size: file.size,
          time: file.lastModified,
          read: async () => new Uint8Array(await file.arrayBuffer()),
        });
      }
    }
  };
  await walk(folder, '');
  return sources;
}

/**
 * Writes web/patch-pending.json (changed + removed paths), copies the patch files over the current
 * generation, deletes removed files, re-hashes the changed paths and returns the new manifest; removes `patch/`.
 * A missing patch file fails before anything is copied; a failure while copying leaves the pending list, which
 * repairPatch reads on the next start. The caller clears the list once the manifest is committed.
 */
export async function applyPatch(
  patch: Download & { kind: 'patched' },
  manifest: Manifest,
  dir: Dir,
  pending: (paths: string[] | null) => Promise<void>,
): Promise<Manifest> {
  try {
    const changed = patch.changed.map((entry) => ({ entry, path: safePath(entry.name) }));
    for (const { path } of changed) {
      if ((await dir.file(`${patch.dir}/${path}`)) === null) {
        throw new ZipError('unreadable', `the patch has no ${path}`);
      }
    }
    await pending([...changed.map(({ path }) => path), ...patch.removed]);
    const files = new Map(manifest.files.map((f) => [f.path, f]));
    for (const { entry, path } of changed) {
      const bytes = await dir.read(`${patch.dir}/${path}`);
      if (bytes === null) throw new ZipError('unreadable', `the patch has no ${path}`);
      await dir.write(`${manifest.dir}/${path}`, bytes);
      files.set(path, {
        path,
        size: bytes.length,
        crc32: entry.crc,
        modified_millis: entry.time,
        sha256: isScore(path) ? await sha256(bytes) : null,
      });
    }
    for (const path of patch.removed) {
      await dir.remove(`${manifest.dir}/${safePath(path)}`);
      files.delete(path);
    }
    return { ...manifest, files: [...files.values()] };
  } finally {
    await dir.remove(patch.dir);
  }
}

/** On start: re-hashes (size, CRC-32, SHA-256) the paths in a leftover patch-pending list, dropping files that are gone. */
export async function repairPatch(
  paths: string[],
  manifest: Manifest,
  dir: Dir,
): Promise<Manifest> {
  const files = new Map(manifest.files.map((f) => [f.path, f]));
  for (const path of paths) {
    const bytes = await dir.read(`${manifest.dir}/${safePath(path)}`);
    if (bytes === null) {
      files.delete(path);
      continue;
    }
    files.set(path, {
      path,
      size: bytes.length,
      crc32: crc32(bytes),
      modified_millis: files.get(path)?.modified_millis ?? null,
      sha256: isScore(path) ? await sha256(bytes) : null,
    });
  }
  return { ...manifest, files: [...files.values()] };
}

/**
 * Applies [patch] as applyPatch does; when it fails part-way, the manifest is re-hashed from the files on disk
 * (repairPatch over the pending paths), so the library still matches its files, and the failure is returned beside
 * it. A failure before anything changed is thrown.
 */
export async function patchLibrary(
  patch: Download & { kind: 'patched' },
  manifest: Manifest,
  dir: Dir,
  pending: (paths: string[] | null) => Promise<void>,
): Promise<{ manifest: Manifest; failure: unknown }> {
  const written: { paths: string[] | null } = { paths: null };
  try {
    const next = await applyPatch(patch, manifest, dir, async (paths) => {
      await pending(paths);
      written.paths = paths;
    });
    return { manifest: next, failure: null };
  } catch (failure) {
    if (written.paths === null) throw failure;
    return { manifest: await repairPatch(written.paths, manifest, dir), failure };
  }
}
