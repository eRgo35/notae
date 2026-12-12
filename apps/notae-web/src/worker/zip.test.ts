import { expect, test } from 'vitest';
import samplesUrl from '../../../../docs/store/notae-samples.zip?url';
import {
  crc32,
  dataSpans,
  dosTime,
  keep,
  readDirectory,
  readEntry,
  safePath,
  type ZipEntry,
} from './zip';
import { decodeCp852 } from './cp852';
import { DOS_DATE, DOS_TIME, makeZip } from './zip-test-helpers';

const blob = (bytes: Uint8Array) => new Blob([bytes as BlobPart]);
const text = (bytes: Uint8Array) => new TextDecoder().decode(bytes);
const names = async (zip: Uint8Array) =>
  (await readDirectory(blob(zip))).entries.map((e) => e.name);
const only = async (zip: Uint8Array) => {
  const [entry] = (await readDirectory(blob(zip))).entries;
  if (!entry) throw new Error('no entry');
  return entry;
};

test('reads the samples ZIP', async () => {
  const samples = await (await fetch(samplesUrl)).blob();
  const d = await readDirectory(samples);
  const kept = d.entries.filter((e) => keep(e.name));
  expect(kept).toHaveLength(12);
  const first = kept.find((e) => e.name === '01 - Adeste fideles.pdf');
  if (!first) throw new Error('no first score');
  const pdf = await readEntry(samples, first);
  expect(pdf).toHaveLength(first.size);
  expect(text(pdf.subarray(0, 5))).toBe('%PDF-');
});

test('inflates an entry and checks its CRC', async () => {
  const zip = await makeZip([{ name: 'a.pdf', data: 'hello' }], { method: 8 });
  const e = await only(zip);
  expect(e.method).toBe(8);
  expect(e.size).toBe(5);
  expect(e.time).toBe(dosTime(DOS_DATE, DOS_TIME));
  expect(text(await readEntry(blob(zip), e))).toBe('hello');
});

test('reads a stored entry', async () => {
  const zip = await makeZip([{ name: 'a.pdf', data: 'stored bytes' }]);
  const e = await only(zip);
  expect(e.method).toBe(0);
  expect(text(await readEntry(blob(zip), e))).toBe('stored bytes');
});

test('a corrupted entry fails as unreadable', async () => {
  for (const method of [0, 8] as const) {
    const zip = await makeZip([{ name: 'a.pdf', data: 'hello hello hello' }], { method });
    const e = await only(zip);
    const flipped = zip.slice();
    const at = e.localOffset + 30 + 'a.pdf'.length;
    flipped[at] = (flipped[at] ?? 0) ^ 0x01;
    await expect(readEntry(blob(flipped), e)).rejects.toMatchObject({ reason: 'unreadable' });
  }
});

test('an entry larger than its stated size fails as unreadable', async () => {
  const zip = await makeZip([{ name: 'a.pdf', data: 'hello hello hello' }], { method: 8 });
  const e = await only(zip);
  await expect(readEntry(blob(zip), { ...e, size: 4 })).rejects.toMatchObject({
    reason: 'unreadable',
  });
});

test('another method fails as unreadable', async () => {
  const zip = await makeZip([{ name: 'a.pdf', data: 'hello' }]);
  const e = await only(zip);
  await expect(readEntry(blob(zip), { ...e, method: 12 })).rejects.toMatchObject({
    reason: 'unreadable',
  });
});

test('CP852 names decode when not UTF-8', async () => {
  const cp852 = new Uint8Array([
    66, 169, 100, 169, 32, 152, 112, 105, 101, 119, 97, 136, 46, 112, 100, 102,
  ]);
  const upper = new Uint8Array([0xa4, 0x8f, 0xa8, 0x9d, 0xe3, 0xe0, 0x97, 0x8d, 0xbd]);
  const lower = new Uint8Array([0xa5, 0x86, 0xa9, 0x88, 0xe4, 0xa2, 0x98, 0xab, 0xbe]);
  const cp852Zip = await makeZip(
    [
      { name: cp852, data: 'x' },
      { name: upper, data: 'y' },
      { name: lower, data: 'z' },
    ],
    { utf8Flag: false },
  );
  expect(await names(cp852Zip)).toEqual(['Będę śpiewał.pdf', 'ĄĆĘŁŃÓŚŹŻ', 'ąćęłńóśźż']);
  const all = decodeCp852(new Uint8Array(Array.from({ length: 256 }, (_, i) => i)));
  expect(all).toHaveLength(256);
  expect(all.slice(0x80, 0x84)).toBe('Çüéâ');
  expect(all.slice(0xfc)).toBe('Řř■ ');
});

test('UTF-8 names stay UTF-8, with or without the flag', async () => {
  for (const utf8Flag of [true, false]) {
    const zip = await makeZip([{ name: 'Gęśla.pdf', data: 'x' }], { utf8Flag });
    expect(await names(zip)).toEqual(['Gęśla.pdf']);
  }
});

test('backslashes become folders and folders are left out', async () => {
  const z = await makeZip([
    { name: 'a/', data: '' },
    { name: 'a\\b.pdf', data: 'x' },
  ]);
  expect(await names(z)).toEqual(['a/b.pdf']);
});

test('a data-descriptor entry reads from the central directory sizes', async () => {
  for (const method of [0, 8] as const) {
    const zip = await makeZip(
      [
        { name: 'a.pdf', data: 'first' },
        { name: 'b.pdf', data: 'second' },
      ],
      { method, dataDescriptor: true },
    );
    const { entries } = await readDirectory(blob(zip));
    expect(
      await Promise.all(entries.map(async (e) => text(await readEntry(blob(zip), e)))),
    ).toEqual(['first', 'second']);
  }
});

test('a ZIP with a comment reads', async () => {
  const zip = await makeZip([{ name: 'a.pdf', data: 'x' }], { comment: 'PK\x05\x06 in a comment' });
  const { end } = await readDirectory(blob(zip));
  expect(end.comment).toBe(17);
  expect(await names(zip)).toEqual(['a.pdf']);
});

test('ZIP64 and comment-less garbage are unreadable, a text file is not a ZIP', async () => {
  const zip = await makeZip([{ name: 'a.pdf', data: 'x' }]);
  const zip64 = zip.slice();
  // The end record's entry count on this disk and in total: 0xFFFF marks ZIP64.
  zip64.set([0xff, 0xff, 0xff, 0xff], zip.length - 22 + 8);
  await expect(readDirectory(blob(zip64))).rejects.toMatchObject({ reason: 'unreadable' });
  const garbage = new Uint8Array([0x50, 0x4b, 3, 4, ...new Array<number>(100).fill(7)]);
  await expect(readDirectory(blob(garbage))).rejects.toMatchObject({ reason: 'unreadable' });
  const truncated = zip.slice(0, zip.length - 30);
  await expect(readDirectory(blob(truncated))).rejects.toMatchObject({ reason: 'unreadable' });
  const plain = new TextEncoder().encode('just some text, not a ZIP');
  await expect(readDirectory(blob(plain))).rejects.toMatchObject({ reason: 'not_zip' });
});

test('keep follows the Android rule', () => {
  expect(['a.pdf', 'A/B.PDF', '.notae/library.json', '.notae/thumbnails/x.png'].every(keep)).toBe(
    true,
  );
  expect(
    [
      '__MACOSX/a.pdf',
      '.hidden.pdf',
      'a/.x.pdf',
      'skany/a.pdf',
      'sources/a.pdf',
      'inne/a.pdf',
      '.notae/.x',
      'a.txt',
    ].some(keep),
  ).toBe(false);
});

test('safePath refuses escapes', () => {
  for (const n of ['../a.pdf', 'a/../../b.pdf', '/a.pdf', '', 'a/..']) {
    expect(() => safePath(n)).toThrow();
  }
  expect(safePath('a/b.pdf')).toBe('a/b.pdf');
});

const entry = (name: string, localOffset: number): ZipEntry => ({
  name,
  crc: 0,
  compressedSize: 0,
  size: 0,
  method: 0,
  localOffset,
  time: 0,
});

test('dataSpans merges to at most three requests', () => {
  const all = [0, 100, 1000, 1100, 5000].map((at) => entry(`x${at}.pdf`, at));
  const changed = [all[0], all[2], all[4]].filter((e) => e !== undefined);
  // Spans 0..100, 1000..1100, 5000..6000: the 900-byte gap is merged before the 3900-byte one.
  expect(dataSpans(changed, all, 6000, 2)).toEqual([
    [0, 1099],
    [5000, 5999],
  ]);
  expect(dataSpans(changed, all, 6000, 3)).toEqual([
    [0, 99],
    [1000, 1099],
    [5000, 5999],
  ]);
  // Touching spans always become one.
  expect(dataSpans(all, all, 6000)).toEqual([[0, 5999]]);
});

test('dataSpans covers only changed entries', () => {
  const all = [entry('a.pdf', 0), entry('b.pdf', 100), entry('c.pdf', 300)];
  expect(dataSpans(all.slice(1, 2), all, 400)).toEqual([[100, 299]]);
});

test('crc32 matches the standard check value', () => {
  expect(crc32(new TextEncoder().encode('123456789'))).toBe(0xcbf43926);
  const enc = new TextEncoder();
  expect(crc32(enc.encode('56789'), crc32(enc.encode('1234')))).toBe(0xcbf43926);
});

test('dosTime reads local time', () => {
  expect(dosTime(DOS_DATE, DOS_TIME)).toBe(new Date(2026, 11, 5, 12, 34, 56).getTime());
});
