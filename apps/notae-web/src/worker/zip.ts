// Reading ZIPs in the browser: a port of the Android app's ZipPatch.kt (the central directory,
// the data spans of an incremental update) and ZipLibrary.kt (which entries a library keeps).
// Entries are inflated with DecompressionStream('deflate-raw'); names are UTF-8, or CP852 when
// they are not (a ZIP made by a Polish Windows tool).
import { decodeCp852 } from './cp852';

/** One file in a ZIP's central directory; [time] in milliseconds, [localOffset] where its local header starts. */
export type ZipEntry = {
  name: string;
  crc: number;
  compressedSize: number;
  size: number;
  method: number;
  localOffset: number;
  time: number;
};

/** Where a ZIP's central directory is, how many entries it holds, and the length of the comment ending the ZIP. */
export type EndRecord = { cdOffset: number; cdSize: number; entries: number; comment: number };

/** Why a ZIP could not be read or become the library; [detail] says more, when there is more. */
export class ZipError extends Error {
  readonly reason: 'not_zip' | 'no_pdfs' | 'no_space' | 'unreadable';
  readonly detail?: string;

  constructor(reason: ZipError['reason'], detail?: string) {
    super(detail ?? reason);
    this.name = 'ZipError';
    this.reason = reason;
    if (detail !== undefined) this.detail = detail;
  }
}

/** The most data requests one update makes; with the tail and the central directory, at most 5 (the server's burst). */
export const MAX_DATA_REQUESTS = 3;

/** The tail read first: the largest end-of-central-directory record (22 bytes and a 65535-byte comment). */
export const TAIL_BYTES = 65_557;

const END_SIGNATURE = 0x06054b50;
/** The size of the end-of-central-directory record without its comment. */
export const END_SIZE = 22;
const CENTRAL_SIGNATURE = 0x02014b50;
const CENTRAL_SIZE = 46;
const LOCAL_SIGNATURE = 0x04034b50;
const LOCAL_SIZE = 30;
const UTF8_FLAG = 0x800;

/** The PC sidecar folder, kept from a ZIP. */
const SIDECAR_DIR = '.notae';
/** Root folders a scan skips (SafLibrary.kt). */
const SKIPPED_ROOT_DIRS = new Set([SIDECAR_DIR, 'sources', 'skany', 'inne']);

const view = (bytes: Uint8Array) => new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);

const bytesOf = async (blob: Blob) => new Uint8Array(await blob.arrayBuffer());

/**
 * The end-of-central-directory record in [tail], the last bytes of a ZIP; null when there is none, or the ZIP is ZIP64
 * or split across disks.
 */
export function findEndRecord(tail: Uint8Array): EndRecord | null {
  const v = view(tail);
  for (let at = tail.length - END_SIZE; at >= 0; at--) {
    if (v.getUint32(at, true) !== END_SIGNATURE) continue;
    // A real record ends exactly where its comment ends: the end of the file.
    const comment = v.getUint16(at + 20, true);
    if (at + END_SIZE + comment !== tail.length) continue;
    const disk = v.getUint16(at + 4, true);
    const cdDisk = v.getUint16(at + 6, true);
    const entries = v.getUint16(at + 10, true);
    const cdSize = v.getUint32(at + 12, true);
    const cdOffset = v.getUint32(at + 16, true);
    if (
      disk !== 0 ||
      cdDisk !== 0 ||
      entries === 0xffff ||
      cdSize === 0xffffffff ||
      cdOffset === 0xffffffff
    ) {
      return null;
    }
    return { cdOffset, cdSize, entries, comment };
  }
  return null;
}

/**
 * The file entries of the central directory [cd] holding [count] entries, folders left out and `\` read as `/`; null
 * when it is malformed or, reading [names] as UTF-8, a name is not UTF-8. As CP852, a name flagged UTF-8 is read as
 * UTF-8, as the JDK's ZipInputStream does.
 */
export function parseCentralDirectory(
  cd: Uint8Array,
  count: number,
  names: 'utf8' | 'cp852',
): ZipEntry[] | null {
  const v = view(cd);
  const utf8 = new TextDecoder('utf-8', { fatal: true });
  const entries: ZipEntry[] = [];
  let at = 0;
  for (let i = 0; i < count; i++) {
    if (at + CENTRAL_SIZE > cd.length || v.getUint32(at, true) !== CENTRAL_SIGNATURE) return null;
    const nameLength = v.getUint16(at + 28, true);
    const extraLength = v.getUint16(at + 30, true);
    const commentLength = v.getUint16(at + 32, true);
    const end = at + CENTRAL_SIZE + nameLength + extraLength + commentLength;
    if (end > cd.length) return null;
    const raw = cd.subarray(at + CENTRAL_SIZE, at + CENTRAL_SIZE + nameLength);
    let decoded: string;
    if (names === 'utf8' || (v.getUint16(at + 8, true) & UTF8_FLAG) !== 0) {
      try {
        decoded = utf8.decode(raw);
      } catch {
        return null;
      }
    } else {
      decoded = decodeCp852(raw);
    }
    const name = decoded.replaceAll('\\', '/');
    const compressedSize = v.getUint32(at + 20, true);
    const size = v.getUint32(at + 24, true);
    const localOffset = v.getUint32(at + 42, true);
    if (compressedSize === 0xffffffff || size === 0xffffffff || localOffset === 0xffffffff)
      return null;
    if (!name.endsWith('/')) {
      entries.push({
        name,
        crc: v.getUint32(at + 16, true),
        compressedSize,
        size,
        method: v.getUint16(at + 10, true),
        localOffset,
        time: dosTime(v.getUint16(at + 14, true), v.getUint16(at + 12, true)),
      });
    }
    at = end;
  }
  return entries;
}

/** A ZIP's DOS date and time, in local time as `ZipEntry.getTime` reads it. */
export function dosTime(date: number, time: number): number {
  return new Date(
    1980 + ((date >> 9) & 0x7f),
    ((date >> 5) & 0x0f) - 1,
    date & 0x1f,
    (time >> 11) & 0x1f,
    (time >> 5) & 0x3f,
    (time & 0x1f) * 2,
  ).getTime();
}

/**
 * The end record and the file entries of [zip]. Throws [ZipError]: 'not_zip' when it does not start as a ZIP does,
 * 'unreadable' when it has no end record, is ZIP64, or its central directory is malformed. Names are read as UTF-8,
 * or as CP852 when one is not UTF-8.
 */
export async function readDirectory(zip: Blob): Promise<{ end: EndRecord; entries: ZipEntry[] }> {
  const head = await bytesOf(zip.slice(0, 4));
  if (head.length < 4 || view(head).getUint32(0, true) !== LOCAL_SIGNATURE) {
    throw new ZipError('not_zip');
  }
  const end = findEndRecord(await bytesOf(zip.slice(Math.max(0, zip.size - TAIL_BYTES))));
  if (!end) throw new ZipError('unreadable', 'no end of central directory (or a ZIP64 one)');
  // The central directory ends where the end record starts: no bytes before the ZIP, none between.
  if (end.cdOffset + end.cdSize !== zip.size - END_SIZE - end.comment) {
    throw new ZipError('unreadable', 'the central directory is not where the end record says');
  }
  const cd = await bytesOf(zip.slice(end.cdOffset, end.cdOffset + end.cdSize));
  const entries =
    parseCentralDirectory(cd, end.entries, 'utf8') ??
    parseCentralDirectory(cd, end.entries, 'cp852');
  if (!entries || entries.some((e) => e.localOffset >= end.cdOffset)) {
    throw new ZipError('unreadable', 'a malformed central directory');
  }
  return { end, entries };
}

const isPdf = (name: string) => name.toLowerCase().endsWith('.pdf');

/**
 * PDFs and the sidecar folder; nothing hidden (a segment starting with a dot, `.notae` aside), nothing from macOS and
 * nothing in the root folders a scan skips.
 */
export function keep(name: string): boolean {
  const segments = name.split('/').filter((s) => s !== '');
  const first = segments[0];
  const last = segments[segments.length - 1];
  if (first === undefined || last === undefined || first === '__MACOSX') return false;
  const sidecar = first === SIDECAR_DIR;
  if (!sidecar && segments.length > 1 && SKIPPED_ROOT_DIRS.has(first)) return false;
  const hidden = segments.slice(sidecar ? 1 : 0).some((s) => s.startsWith('.'));
  return !hidden && (sidecar || isPdf(last));
}

/** [name] as a path inside the library, without empty and `.` segments; throws [ZipError] 'unreadable' when it leaves it. */
export function safePath(name: string): string {
  const segments = name.split('/');
  if (name.startsWith('/') || segments.includes('..')) {
    throw new ZipError('unreadable', `an entry leaves the folder: ${name}`);
  }
  const path = segments.filter((s) => s !== '' && s !== '.').join('/');
  if (path === '') throw new ZipError('unreadable', `an entry without a name: ${name}`);
  return path;
}

/**
 * [entry]'s data in [zip], read from its local header on and inflated when it is deflated, never more than its own
 * size. Throws [ZipError] 'unreadable' for a method other than stored or deflated, or data that does not match the
 * entry's size and CRC-32.
 */
export async function readEntry(zip: Blob, entry: ZipEntry): Promise<Uint8Array> {
  const mismatch = () =>
    new ZipError('unreadable', `${entry.name} does not match its size and CRC-32`);
  if (entry.method !== 0 && entry.method !== 8) {
    throw new ZipError('unreadable', `${entry.name} uses compression method ${entry.method}`);
  }
  const header = await bytesOf(zip.slice(entry.localOffset, entry.localOffset + LOCAL_SIZE));
  const v = view(header);
  if (header.length < LOCAL_SIZE || v.getUint32(0, true) !== LOCAL_SIGNATURE) {
    throw new ZipError('unreadable', `no local header for ${entry.name}`);
  }
  const start = entry.localOffset + LOCAL_SIZE + v.getUint16(26, true) + v.getUint16(28, true);
  const data = zip.slice(start, start + entry.compressedSize);
  if (data.size !== entry.compressedSize)
    throw new ZipError('unreadable', `${entry.name} ends early`);
  let out: Uint8Array;
  if (entry.method === 0) {
    if (entry.compressedSize !== entry.size) throw mismatch();
    out = await bytesOf(data);
  } else {
    out = await inflate(data, entry.size, entry.name, mismatch);
  }
  if (crc32(out) !== entry.crc) throw mismatch();
  return out;
}

/** The raw deflate stream [data] inflated, failing with [mismatch] once it grows past [size] bytes. */
async function inflate(
  data: Blob,
  size: number,
  name: string,
  mismatch: () => ZipError,
): Promise<Uint8Array> {
  const reader = data.stream().pipeThrough(new DecompressionStream('deflate-raw')).getReader();
  const chunks: Uint8Array[] = [];
  let written = 0;
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      written += value.length;
      if (written > size) {
        await reader.cancel();
        throw mismatch();
      }
      chunks.push(value);
    }
  } catch (error) {
    if (error instanceof ZipError) throw error;
    throw new ZipError('unreadable', `${name} does not inflate: ${String(error)}`);
  }
  if (written !== size) throw mismatch();
  const out = new Uint8Array(size);
  let at = 0;
  for (const chunk of chunks) {
    out.set(chunk, at);
    at += chunk.length;
  }
  return out;
}

/**
 * The byte ranges (inclusive) to fetch for [changed] entries: each runs from its local header to the next entry's in
 * [all] (or to the central directory at [cdOffset]). Touching ranges become one; then the ranges with the smallest gap
 * between them are merged until there are at most [maxRequests].
 */
export function dataSpans(
  changed: ZipEntry[],
  all: ZipEntry[],
  cdOffset: number,
  maxRequests: number = MAX_DATA_REQUESTS,
): [number, number][] {
  const offsets = all.map((e) => e.localOffset).sort((a, b) => a - b);
  const spans: [number, number][] = changed
    .map((e) => e.localOffset)
    .sort((a, b) => a - b)
    .map((start) => [start, (offsets.find((o) => o > start) ?? cdOffset) - 1]);
  const merge = (i: number) => {
    const [a, b] = [spans[i], spans[i + 1]];
    if (a && b) spans.splice(i, 2, [a[0], b[1]]);
  };
  let i = 0;
  while (i < spans.length - 1) {
    const [a, b] = [spans[i], spans[i + 1]];
    if (a && b && a[1] + 1 >= b[0]) merge(i);
    else i++;
  }
  while (spans.length > Math.max(maxRequests, 1)) {
    let at = 0;
    let smallest = Infinity;
    for (let j = 0; j < spans.length - 1; j++) {
      const [a, b] = [spans[j], spans[j + 1]];
      if (a && b && b[0] - a[1] < smallest) {
        smallest = b[0] - a[1];
        at = j;
      }
    }
    merge(at);
  }
  return spans;
}

const CRC_TABLE = (() => {
  const table = new Uint32Array(256);
  for (let n = 0; n < 256; n++) {
    let c = n;
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    table[n] = c >>> 0;
  }
  return table;
})();

/** The CRC-32 of [bytes], continuing from [seed] (the CRC-32 of the bytes before them). */
export function crc32(bytes: Uint8Array, seed = 0): number {
  let c = ~seed;
  for (const b of bytes) c = (CRC_TABLE[(c ^ b) & 0xff] ?? 0) ^ (c >>> 8);
  return ~c >>> 0;
}
