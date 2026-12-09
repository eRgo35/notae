import { expect, test, vi } from 'vitest';
import samplesUrl from '../../../../docs/store/notae-samples.zip?url';
import { MemoryDir } from './dir';
import { unpackZip } from './library';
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
