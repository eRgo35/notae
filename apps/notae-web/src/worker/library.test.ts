import { expect, test, vi } from 'vitest';
import samplesUrl from '../../../../docs/store/notae-samples.zip?url';
import { MemoryDir } from './dir';
import {
  applyPatch,
  isGeneration,
  lacksLibraryData,
  staleGenerations,
  patchLibrary,
  repairPatch,
  folderSources,
  sha256,
  unpackSources,
  unpackZip,
  type Manifest,
} from './library';
import type { Download } from './link';
import { readDirectory, ZipError } from './zip';
import { makeZip } from './zip-test-helpers';

const samples = async () => (await fetch(samplesUrl)).blob();
const blob = (bytes: Uint8Array) => new Blob([bytes as BlobPart]);

const reason = async (promise: Promise<unknown>) => {
  try {
    await promise;
  } catch (error) {
    if (error instanceof ZipError) return error.reason;
    throw error;
  }
  throw new Error('did not fail');
};

test('unpacks the samples into a new generation with hashed PDFs', async () => {
  const d = new MemoryDir();
  const { manifest, sidecar } = await unpackZip(await samples(), d);
  expect(manifest.version).toBe(1);
  expect(manifest.dir).toMatch(/^g\d+$/);
  expect(manifest.files.filter((f) => f.sha256)).toHaveLength(12);
  expect(manifest.files[0]!.sha256).toMatch(/^[0-9a-f]{64}$/);
  expect(await d.list(manifest.dir)).toHaveLength(12);
  expect(sidecar).toBeNull();
});

test('hashes with SHA-256 and reports progress', async () => {
  const d = new MemoryDir();
  const progress: [number, number][] = [];
  const zip = await makeZip([
    { name: 'a.pdf', data: 'abc' },
    { name: 'b/c.pdf', data: '' },
  ]);
  const { manifest } = await unpackZip(blob(zip), d, (done, total) => progress.push([done, total]));
  expect(manifest.files).toEqual([
    {
      path: 'a.pdf',
      size: 3,
      crc32: 0x352441c2,
      modified_millis: expect.any(Number),
      sha256: 'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad',
    },
    expect.objectContaining({ path: 'b/c.pdf', size: 0 }),
  ]);
  expect(await d.read(`${manifest.dir}/b/c.pdf`)).toEqual(new Uint8Array());
  expect(progress).toEqual([
    [1, 2],
    [2, 2],
  ]);
});

test('keeps the sidecar and returns its bytes', async () => {
  const d = new MemoryDir();
  const zip = await makeZip([
    { name: 'a.pdf', data: 'score' },
    { name: '.notae/library.json', data: '{"version":1}' },
    { name: '__MACOSX/a.pdf', data: 'skipped' },
  ]);
  const { manifest, sidecar } = await unpackZip(blob(zip), d);
  expect(new TextDecoder().decode(sidecar!)).toBe('{"version":1}');
  const file = manifest.files.find((f) => f.path === '.notae/library.json');
  expect(file).toMatchObject({ size: 13, sha256: null });
  expect(manifest.files.map((f) => f.path)).toEqual(['a.pdf', '.notae/library.json']);
  expect(await d.list(manifest.dir)).toEqual(['a.pdf', '.notae']);
});

test('keeps the native notation, which is not a score', async () => {
  const d = new MemoryDir();
  const notation = `.notae/notation/${'a'.repeat(64)}/chant.pdf`;
  const zip = await makeZip([
    { name: 'a.pdf', data: 'score' },
    { name: notation, data: 'lines' },
  ]);
  const { manifest } = await unpackZip(blob(zip), d);
  expect(await d.read(`${manifest.dir}/${notation}`)).toEqual(new TextEncoder().encode('lines'));
  expect(manifest.files.find((f) => f.path === notation)).toMatchObject({ size: 5, sha256: null });
});

test('only a package without library data lacks it', () => {
  expect(lacksLibraryData(['schola.ntz'], null)).toBe(true);
  expect(lacksLibraryData(['Schola.NTZ'], null)).toBe(true);
  expect(lacksLibraryData(['nutki', 'schola.ntz'], null)).toBe(true); // a short link's file
  expect(lacksLibraryData(['schola.ntz', '42'], null)).toBe(true);
  expect(lacksLibraryData(['schola.ntz'], new Uint8Array())).toBe(false);
  expect(lacksLibraryData(['schola.zip', 'ntz'], null)).toBe(false);
});

test('a ZIP without PDFs fails and leaves no folder', async () => {
  const d = new MemoryDir();
  const zip = await makeZip([
    { name: 'notes.txt', data: 'text' },
    { name: '.notae/library.json', data: '{}' },
  ]);
  expect(await reason(unpackZip(blob(zip), d))).toBe('no_pdfs');
  expect(await d.list('')).toEqual([]);
});

test('a file that is not a ZIP fails', async () => {
  const d = new MemoryDir();
  expect(await reason(unpackZip(new Blob(['just text']), d))).toBe('not_zip');
  expect(await d.list('')).toEqual([]);
});

test('too little space fails before writing', async () => {
  const d = new MemoryDir(10 * 1024 * 1024);
  expect(await reason(unpackZip(await samples(), d))).toBe('no_space');
  expect(await d.list('')).toEqual([]);
});

test('a full disk while writing fails as no space and leaves no folder', async () => {
  class FullDir extends MemoryDir {
    override async write(path: string, bytes: Uint8Array): Promise<void> {
      if (path.endsWith('b.pdf')) {
        throw new DOMException('full', 'QuotaExceededError');
      }
      await super.write(path, bytes);
    }
  }
  const d = new FullDir();
  const zip = await makeZip([
    { name: 'a.pdf', data: 'one' },
    { name: 'b.pdf', data: 'two' },
  ]);
  expect(await reason(unpackZip(blob(zip), d))).toBe('no_space');
  expect(await d.list('')).toEqual([]);
});

test('an interrupted unpack keeps the old library', async () => {
  const d = new MemoryDir();
  const a = await unpackZip(blob(await makeZip([{ name: 'old.pdf', data: 'old score' }])), d);
  const zip = await makeZip([
    { name: 'a.pdf', data: 'one' },
    { name: 'b.pdf', data: 'two' },
    { name: 'c.pdf', data: 'three' },
  ]);
  const third = (await readDirectory(blob(zip))).entries[2]!;
  const at = third.localOffset + 30 + 'c.pdf'.length;
  zip[at] = (zip[at] ?? 0) ^ 0x01; // the CRC no longer matches
  // A later generation than A's, even within the same millisecond.
  await new Promise((resolve) => setTimeout(resolve, 2));
  expect(await reason(unpackZip(blob(zip), d))).toBe('unreadable');
  expect(await d.list('')).toEqual([a.manifest.dir]);
  expect(await d.list(a.manifest.dir)).toEqual(['old.pdf']);
});

test('a file that cannot be read fails as unreadable', async () => {
  class GoneBlob extends Blob {
    override slice(): Blob {
      return this;
    }
    override arrayBuffer(): Promise<ArrayBuffer> {
      return Promise.reject(new DOMException('the file changed', 'NotReadableError'));
    }
  }
  const d = new MemoryDir();
  expect(await reason(unpackZip(new GoneBlob(['PK']), d))).toBe('unreadable');
  expect(await d.list('')).toEqual([]);
});

test('free space that cannot be read fails as unreadable', async () => {
  class NoEstimate extends MemoryDir {
    override free(): Promise<number> {
      return Promise.reject(new Error('no estimate'));
    }
  }
  const d = new NoEstimate();
  const zip = await makeZip([{ name: 'a.pdf', data: 'one' }]);
  expect(await reason(unpackZip(blob(zip), d))).toBe('unreadable');
  expect(await d.list('')).toEqual([]);
});

test('a failing cleanup keeps the original failure', async () => {
  class Stuck extends MemoryDir {
    override remove(): Promise<void> {
      return Promise.reject(new Error('stuck'));
    }
  }
  const zip = await makeZip([{ name: 'a.pdf', data: 'one' }]);
  zip[35] = (zip[35] ?? 0) ^ 0x01; // a.pdf's first byte: the CRC no longer matches
  const warn = vi.spyOn(console, 'warn').mockImplementation(() => {});
  expect(await reason(unpackZip(blob(zip), new Stuck()))).toBe('unreadable');
  expect(warn).toHaveBeenCalledOnce();
  warn.mockRestore();
});

/** A library of a.pdf, b.pdf and c.pdf, and a patch that changes a.pdf and b.pdf and removes c.pdf. */
async function patchedLibrary(d: MemoryDir) {
  const { manifest } = await unpackZip(
    blob(
      await makeZip([
        { name: 'a.pdf', data: 'one' },
        { name: 'b.pdf', data: 'two' },
        { name: 'c.pdf', data: 'three' },
      ]),
    ),
    d,
  );
  const next = await makeZip([
    { name: 'a.pdf', data: 'one, again' },
    { name: 'b.pdf', data: 'two, again' },
  ]);
  const { entries } = await readDirectory(blob(next));
  await d.write('patch/a.pdf', new TextEncoder().encode('one, again'));
  await d.write('patch/b.pdf', new TextEncoder().encode('two, again'));
  const patch: Download & { kind: 'patched' } = {
    kind: 'patched',
    dir: 'patch',
    changed: entries,
    removed: ['c.pdf'],
    etag: null,
    lastModified: null,
    target: 'http://127.0.0.1/a.zip',
  };
  return { manifest, patch };
}

const text = (s: string) => new TextEncoder().encode(s);

test('a patch replaces changed files, removes the gone ones and re-hashes', async () => {
  const d = new MemoryDir();
  const { manifest, patch } = await patchedLibrary(d);
  const pending: (string[] | null)[] = [];
  const next: Manifest = await applyPatch(patch, manifest, d, async (paths) => {
    pending.push(paths);
  });
  expect(pending).toEqual([['a.pdf', 'b.pdf', 'c.pdf']]);
  expect(next.dir).toBe(manifest.dir);
  expect(next.files).toEqual([
    expect.objectContaining({ path: 'a.pdf', size: 10, sha256: await sha256(text('one, again')) }),
    expect.objectContaining({ path: 'b.pdf', size: 10, sha256: await sha256(text('two, again')) }),
  ]);
  expect(await d.read(`${manifest.dir}/a.pdf`)).toEqual(text('one, again'));
  expect(await d.list(manifest.dir)).toEqual(['a.pdf', 'b.pdf']);
  expect(await d.list('patch')).toEqual([]);
});

test('a patch without its files changes nothing', async () => {
  const d = new MemoryDir();
  const { manifest, patch } = await patchedLibrary(d);
  await d.remove('patch/b.pdf');
  const pending = vi.fn(async () => {});
  await expect(applyPatch(patch, manifest, d, pending)).rejects.toThrow('the patch has no b.pdf');
  expect(pending).not.toHaveBeenCalled();
  expect(await d.read(`${manifest.dir}/a.pdf`)).toEqual(text('one'));
});

test('an interrupted patch is repaired on the next start', async () => {
  class Breaks extends MemoryDir {
    writes = 0;
    armed = false;
    override async write(path: string, bytes: Uint8Array): Promise<void> {
      if (this.armed && ++this.writes === 2) throw new DOMException('gone', 'UnknownError');
      await super.write(path, bytes);
    }
  }
  const d = new Breaks();
  const { manifest, patch } = await patchedLibrary(d);
  d.armed = true;
  let pending: string[] | null = null;
  await expect(
    applyPatch(patch, manifest, d, async (paths) => {
      pending = paths;
    }),
  ).rejects.toThrow('gone');
  expect(pending).toEqual(['a.pdf', 'b.pdf', 'c.pdf']);
  const repaired = await repairPatch(pending!, manifest, d);
  for (const path of ['a.pdf', 'b.pdf', 'c.pdf']) {
    const file = repaired.files.find((f) => f.path === path);
    expect(file?.sha256).toBe(await sha256((await d.read(`${manifest.dir}/${path}`))!));
  }
  expect(repaired.files.find((f) => f.path === 'a.pdf')?.size).toBe(10);
});

test('a repair drops the files that are gone', async () => {
  const d = new MemoryDir();
  const { manifest } = await patchedLibrary(d);
  await d.remove(`${manifest.dir}/c.pdf`);
  const repaired = await repairPatch(['c.pdf'], manifest, d);
  expect(repaired.files.map((f) => f.path)).toEqual(['a.pdf', 'b.pdf']);
});

test('a patch that fails part-way is re-hashed at once', async () => {
  class Breaks extends MemoryDir {
    writes = 0;
    armed = false;
    override async write(path: string, bytes: Uint8Array): Promise<void> {
      if (this.armed && ++this.writes === 2) throw new DOMException('gone', 'UnknownError');
      await super.write(path, bytes);
    }
  }
  const d = new Breaks();
  const { manifest, patch } = await patchedLibrary(d);
  d.armed = true;
  const { manifest: next, failure } = await patchLibrary(patch, manifest, d, async () => {});
  expect(failure).toBeInstanceOf(DOMException);
  expect(await d.read(`${manifest.dir}/a.pdf`)).toEqual(text('one, again'));
  for (const file of next.files) {
    const bytes = (await d.read(`${manifest.dir}/${file.path}`))!;
    expect(file.sha256).toBe(await sha256(bytes));
    expect(file.size).toBe(bytes.length);
  }
});

test('a patch that fails before changing anything is thrown', async () => {
  const d = new MemoryDir();
  const { manifest, patch } = await patchedLibrary(d);
  await d.remove('patch/a.pdf');
  await expect(patchLibrary(patch, manifest, d, async () => {})).rejects.toThrow(
    'the patch has no a.pdf',
  );
});

test('only g<millis> is a generation folder', () => {
  expect(isGeneration('g1733400000000')).toBe(true);
  for (const name of ['', 'g', 'g1/..', '../g1', 'G1', 'g1x', 'patch', 'download.zip']) {
    expect(isGeneration(name)).toBe(false);
  }
});

test('only generations certainly left over are stale: never the recorded one, nor the newest when none is', () => {
  const names = ['g1700000000000', 'g1800000000000', 'g900000000000', 'download.zip', 'patch'];
  expect(staleGenerations(names, 'g1700000000000')).toEqual(['g1800000000000', 'g900000000000']);
  // The core has no library on record (lost, or not yet written): the newest stays, it may be the library.
  expect(staleGenerations(names, null)).toEqual(['g1700000000000', 'g900000000000']);
  expect(staleGenerations(['g1700000000000'], null)).toEqual([]);
  // A record that names no generation folder removes nothing.
  expect(staleGenerations(names, '../g1')).toEqual([]);
});

test('a library unpacks into a generation folder', async () => {
  const d = new MemoryDir();
  const { manifest } = await unpackZip(await samples(), d);
  expect(isGeneration(manifest.dir)).toBe(true);
});

// A directory handle made of plain objects: a tree of names to file contents or subtrees.
type Tree = { [name: string]: string | Tree };
const fakeFolder = (tree: Tree, name = 'root'): FileSystemDirectoryHandle =>
  ({
    kind: 'directory',
    name,
    async *entries() {
      for (const [n, v] of Object.entries(tree)) {
        yield [
          n,
          typeof v === 'string'
            ? {
                kind: 'file',
                name: n,
                getFile: async () => new File([v], n, { lastModified: 1234 }),
              }
            : fakeFolder(v, n),
        ];
      }
    },
  }) as unknown as FileSystemDirectoryHandle;

test('a folder gives its PDFs by relative paths, nothing hidden or from macOS', async () => {
  const folder = fakeFolder({
    'a.pdf': 'abc',
    sub: { 'b.pdf': '' },
    '.Trash-1000': { 'x.pdf': 'x' },
    __MACOSX: { 'y.pdf': 'y' },
    'notes.txt': 'n',
    sub2: { __MACOSX: { 'z.pdf': 'z' } },
  });
  const sources = await folderSources(folder);
  expect(sources.map((s) => s.path).sort()).toEqual(['a.pdf', 'sub/b.pdf', 'sub2/__MACOSX/z.pdf']);
});

test('a folder unpacks into a new generation with sizes, CRC-32 and SHA-256', async () => {
  const d = new MemoryDir();
  const sources = await folderSources(fakeFolder({ 'a.pdf': 'abc', sub: { 'b.pdf': '' } }));
  const { manifest } = await unpackSources(sources, d);
  const a = manifest.files.find((f) => f.path === 'a.pdf');
  expect(a).toEqual({
    path: 'a.pdf',
    size: 3,
    crc32: 0x352441c2,
    modified_millis: 1234,
    sha256: 'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad',
  });
  expect(manifest.files.find((f) => f.path === 'sub/b.pdf')).toMatchObject({ size: 0 });
  expect(await d.read(`${manifest.dir}/a.pdf`)).toEqual(new TextEncoder().encode('abc'));
  expect(await d.list(manifest.dir)).toHaveLength(2);
});

test('a folder without PDFs fails with no_pdfs and writes nothing', async () => {
  const d = new MemoryDir();
  const sources = await folderSources(fakeFolder({ 'notes.txt': 'n' }));
  expect(await reason(unpackSources(sources, d))).toBe('no_pdfs');
  expect(await d.list('')).toEqual([]);
});
