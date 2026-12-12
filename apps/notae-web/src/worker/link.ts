// The library from a link: a port of the Android app's LinkLibrary.kt (the download, conditional
// on ETag and Last-Modified) and ZipPatch.kt's checkLinkIncremental (the ZIP's tail and central
// directory, then only the changed entries' bytes, with HTTP ranges). The app key goes only to
// KEY_HOSTS, and a request that carries it never follows a redirect (maintainer decision E2).
import type { Dir, FileSink } from './dir';
import { sha256, SPARE_BYTES, type Manifest } from './library';
import {
  dataSpans,
  END_SIZE,
  findEndRecord,
  keep,
  parseCentralDirectory,
  readEntry,
  safePath,
  TAIL_BYTES,
  ZipError,
  type EndRecord,
  type ZipEntry,
} from './zip';

export const KEY_HEADER = 'X-Notae-Key';

/** Test builds also take plain-http loopback links and send the key to the test ZIP server. */
const TEST_BUILD = import.meta.env.MODE === 'test' || import.meta.env.MODE === 'e2e';

/** The only hosts the app key goes to: the maintainer's file server and short links. */
export const KEY_HOSTS: readonly string[] = TEST_BUILD
  ? ['files.c2yz.com', 'czyz.icu', '127.0.0.1']
  : ['files.c2yz.com', 'czyz.icu'];

/** A deterrent for bots that find the short links, not a secret from users; empty: no header. */
const APP_KEY = (import.meta.env.VITE_NOTAE_KEY as string | undefined) ?? '';

/** The least time between two automatic checks of the link. */
export const CHECK_INTERVAL_MS = 3_600_000;

/** Above this share of the ZIP's bytes, one full download is cheaper than several range requests. */
const FULL_DOWNLOAD_SHARE = 0.6;

/** The largest central directory read; a bigger one (about 100 000 entries) makes the update a full download. */
const MAX_CD_BYTES = 16 * 1024 * 1024;

/** How often a download reports its progress: every 256 KiB. */
const PROGRESS_STEP = 256 * 1024;

/** Where a whole downloaded ZIP is kept, in the library folder, until it is unpacked. */
export const DOWNLOAD_FILE = 'download.zip';

/** Where the changed entries of an incremental update are kept, in the library folder, until applied. */
export const PATCH_DIR = 'patch';

/** The link the library comes from, and what Notae knew about the file behind it at the last check. */
export type LinkState = {
  url: string;
  /** Where keyed requests go: the link once its redirects are followed. */
  target: string | null;
  etag: string | null;
  lastModified: string | null;
  sha256: string | null;
  checkedAt: number;
};

export type { LinkStatus } from '../lib/protocol';

/** What a request for the link brought; [target] is where the request went. */
export type Download =
  | { kind: 'not_modified'; target: string }
  | {
      kind: 'fetched';
      zip: Blob;
      etag: string | null;
      lastModified: string | null;
      sha256: string;
      target: string;
    }
  | {
      kind: 'patched';
      dir: string;
      changed: ZipEntry[];
      removed: string[];
      etag: string | null;
      lastModified: string | null;
      target: string;
    };

type Fetched = Download & { kind: 'fetched' };
type Patched = Download & { kind: 'patched' };

/** Why the link could not be downloaded; [detail] says more, for the log. */
export class LinkError extends Error {
  readonly reason: 'offline' | 'http' | 'not_zip' | 'no_space';
  readonly detail?: string;

  constructor(reason: LinkError['reason'], detail?: string) {
    super(detail ?? reason);
    this.name = 'LinkError';
    this.reason = reason;
    if (detail !== undefined) this.detail = detail;
  }
}

const isLoopback = (host: string) => host === '127.0.0.1' || host === 'localhost';

/** [text] as an `https://` address, with the scheme added when it names none; null for anything else. */
export function linkAddress(text: string): string | null {
  const trimmed = text.trim();
  if (trimmed === '') return null;
  const head = trimmed.split('/')[0] ?? '';
  const address = trimmed.includes('://') || head.includes(':') ? trimmed : `https://${trimmed}`;
  let url: URL;
  try {
    url = new URL(address);
  } catch {
    return null;
  }
  if (url.hostname === '') return null;
  if (url.protocol === 'https:') return address;
  if (TEST_BUILD && url.protocol === 'http:' && isLoopback(url.hostname)) return address;
  return null;
}

/** The last part of [url]'s path, decoded; '' when it has none. */
export function linkFile(url: string): string {
  let last: string;
  try {
    const parts = new URL(url).pathname.split('/').filter((s) => s !== '');
    last = parts.pop() ?? '';
  } catch {
    return '';
  }
  try {
    return decodeURIComponent(last);
  } catch {
    // Not percent-encoded as it should be: the name as it is.
    return last;
  }
}

/** A name for the library from [url]: its last path part without `.zip` or `.ntz`, or its host. */
export function linkName(url: string): string {
  const name = linkFile(url).replace(/\.(zip|ntz)$/i, '');
  if (name.trim() !== '') return name;
  try {
    return new URL(url).hostname || url;
  } catch {
    return url;
  }
}

/**
 * Whether [url] is on a key host over https, on its own port and with no user in it (or, in test builds, over loopback
 * http on any port).
 */
function isKeyHost(url: string): boolean {
  let parsed: URL;
  try {
    parsed = new URL(url);
  } catch {
    return false;
  }
  const loopback = TEST_BUILD && parsed.protocol === 'http:' && isLoopback(parsed.hostname);
  const secure = (parsed.protocol === 'https:' && parsed.port === '') || loopback;
  const noUser = parsed.username === '' && parsed.password === '';
  return secure && noUser && KEY_HOSTS.includes(parsed.hostname);
}

async function request(
  url: string,
  headers: Record<string, string>,
  keyed: boolean,
  signal?: AbortSignal,
): Promise<Response> {
  try {
    return await fetch(url, {
      headers: keyed ? { ...headers, [KEY_HEADER]: APP_KEY } : headers,
      cache: 'no-store',
      // A redirect never carries the key to another host.
      redirect: keyed ? 'error' : 'follow',
      signal: signal ?? null,
    });
  } catch (error) {
    if (error instanceof TypeError) throw new LinkError('offline', String(error));
    throw error;
  }
}

/**
 * fetch with `cache: 'no-store'`; adds X-Notae-Key (when VITE_NOTAE_KEY is set) only if the host of `url` is in
 * KEY_HOSTS, and then uses `redirect: 'error'`; otherwise `redirect: 'follow'`. A TypeError → LinkError('offline').
 */
export function linkFetch(
  url: string,
  headers: Record<string, string>,
  signal?: AbortSignal,
): Promise<Response> {
  return request(url, headers, APP_KEY !== '' && isKeyHost(url), signal);
}

/** Drops the body of a response not read. */
function discard(response: Response): void {
  response.body?.cancel().catch(() => undefined);
}

/** Where [url] leads once its redirects are followed, asked without the key; the body is not read. */
async function finalUrl(url: string): Promise<string> {
  const response = await request(url, {}, false);
  discard(response);
  return response.url || url;
}

/**
 * The first answer for the link, asked with [headers], and the target the later requests go to. Keyed requests go to
 * `state.target` when set, else to the link itself when its host is in KEY_HOSTS. Any other link is asked once
 * without the key, following its redirects (a short link); when they end on a key host, that answer is dropped and
 * the final URL asked again with the key. A keyed request fails as offline also when its target redirects (a short
 * link on a key host, a target that moved): the link is then resolved again once without the key and, if it leads
 * elsewhere, asked there. A key host that leads to another host is refused, so that host never sees the request.
 */
async function openLink(
  url: string,
  state: LinkState | null,
  headers: Record<string, string>,
): Promise<{ response: Response; target: string }> {
  if (!state?.target && !isKeyHost(url)) {
    const response = await request(url, headers, false);
    const target = response.url || url;
    if (APP_KEY === '' || !isKeyHost(target)) return { response, target };
    discard(response);
    return { response: await linkFetch(target, headers), target };
  }
  const target = state?.target ?? url;
  try {
    return { response: await linkFetch(target, headers), target };
  } catch (error) {
    if (!(error instanceof LinkError && error.reason === 'offline') || !isKeyHost(target)) {
      throw error;
    }
    const again = await finalUrl(url);
    if (again === target) throw error;
    if (isKeyHost(url) && !isKeyHost(again)) {
      throw new LinkError('http', `${url} leads to another host: ${again}`);
    }
    return { response: await linkFetch(again, headers), target: again };
  }
}

function conditional(state: LinkState | null): Record<string, string> {
  const headers: Record<string, string> = {};
  if (state?.etag) headers['If-None-Match'] = state.etag;
  if (state?.lastModified) headers['If-Modified-Since'] = state.lastModified;
  return headers;
}

const isQuotaError = (error: unknown) =>
  error instanceof DOMException && error.name === 'QuotaExceededError';

async function readChunk(
  reader: ReadableStreamDefaultReader<Uint8Array>,
): Promise<ReadableStreamReadResult<Uint8Array>> {
  try {
    return await reader.read();
  } catch (error) {
    if (error instanceof TypeError) throw new LinkError('offline', String(error));
    throw error;
  }
}

const isZipHead = (head: Uint8Array) =>
  head[0] === 0x50 && head[1] === 0x4b && head[2] === 3 && head[3] === 4;

/** Saves the whole ZIP [response] answers with to DOWNLOAD_FILE, checking its head and the free space. */
async function saveZip(
  response: Response,
  target: string,
  dir: Dir,
  onProgress: (read: number, total: number) => void,
): Promise<Fetched> {
  const header = response.headers.get('Content-Length');
  const length = header !== null && /^\d+$/.test(header.trim()) ? Number(header) : -1;
  const free = await dir.free();
  if (length > 0 && free - length < SPARE_BYTES) {
    discard(response);
    throw new LinkError('no_space');
  }
  const reader = response.body?.getReader();
  if (reader === undefined) throw new LinkError('not_zip');
  let sink: FileSink | null = null;
  let written = 0;
  try {
    const first: Uint8Array[] = [];
    let reported = 0;
    for (;;) {
      const { done, value } = await readChunk(reader);
      if (done) break;
      written += value.length;
      if (sink === null) {
        first.push(value);
        if (written < 4) continue;
        const head = new Uint8Array(await new Blob(first as BlobPart[]).slice(0, 4).arrayBuffer());
        if (!isZipHead(head)) throw new LinkError('not_zip');
        sink = await dir.create(DOWNLOAD_FILE);
        for (const chunk of first) await sink.append(chunk);
      } else {
        await sink.append(value);
      }
      if (written - reported >= PROGRESS_STEP) {
        reported = written;
        onProgress(written, length);
      }
      if (free - written < SPARE_BYTES) throw new LinkError('no_space');
    }
    if (sink === null) throw new LinkError('not_zip');
    onProgress(written, length);
    if (length >= 0 && written !== length) {
      throw new LinkError('http', `the download stopped after ${written} of ${length} bytes`);
    }
    const done = sink;
    sink = null;
    await done.close();
  } catch (error) {
    await reader.cancel().catch(() => undefined);
    if (sink !== null) await sink.close().catch(() => undefined);
    await dir.remove(DOWNLOAD_FILE).catch(() => undefined);
    if (isQuotaError(error)) throw new LinkError('no_space');
    throw error;
  }
  const zip = await dir.file(DOWNLOAD_FILE);
  if (zip === null) throw new LinkError('http', 'the download is gone');
  return {
    kind: 'fetched',
    zip,
    etag: response.headers.get('ETag'),
    lastModified: response.headers.get('Last-Modified'),
    sha256: await sha256(new Uint8Array(await zip.arrayBuffer())),
    target,
  };
}

/**
 * Downloads the ZIP behind [url] into DOWNLOAD_FILE of [dir], asking only for one newer than `state.etag` /
 * `state.lastModified`.
 */
export async function downloadLink(
  url: string,
  state: LinkState | null,
  dir: Dir,
  onProgress: (read: number, total: number) => void,
): Promise<Download> {
  const { response, target } = await openLink(url, state, conditional(state));
  if (response.status === 304) {
    discard(response);
    return { kind: 'not_modified', target };
  }
  if (!response.ok) {
    discard(response);
    throw new LinkError('http', `HTTP ${response.status}`);
  }
  return saveZip(response, target, dir, onProgress);
}

/** At most [max] bytes of [response]'s body: a server cannot make Notae hold more than it asked for. */
async function readAtMost(response: Response, max: number): Promise<Uint8Array> {
  const reader = response.body?.getReader();
  if (reader === undefined) return new Uint8Array();
  const chunks: Uint8Array[] = [];
  let got = 0;
  try {
    while (got < max) {
      const { done, value } = await readChunk(reader);
      if (done) break;
      chunks.push(value);
      got += value.length;
    }
  } finally {
    await reader.cancel().catch(() => undefined);
  }
  return new Uint8Array(await new Blob(chunks as BlobPart[]).slice(0, max).arrayBuffer());
}

/** The size after the `/` of a `Content-Range: bytes a-b/size` header; null when missing or `*`. */
function totalSize(header: string | null): number | null {
  const size = header?.split('/').pop()?.trim() ?? '';
  return /^\d+$/.test(size) ? Number(size) : null;
}

/** A range answered with the whole file (the ZIP changed meanwhile): [download] is that file, saved. */
class WholeFile extends Error {
  constructor(readonly download: Fetched) {
    super('the whole file');
  }
}

/** The library path of a ZIP entry; one that leaves the library fails the check. */
function libraryPath(name: string): string {
  try {
    return safePath(name);
  } catch (error) {
    throw new LinkError('http', error instanceof Error ? error.message : String(error));
  }
}

/**
 * Checks [url] for a newer ZIP than `state.etag` / `state.lastModified` and downloads only what differs from
 * [manifest]: the ZIP's tail and central directory, then the changed entries into PATCH_DIR of [dir]. It falls back to
 * a whole download when the server does not serve ranges or answers a range with the whole file (the ZIP was replaced
 * meanwhile), when the ZIP is one this cannot read (ZIP64, names not in UTF-8, a method other than stored or deflated,
 * offsets that do not add up), when it keeps no PDF, or when most of it changed. Another answer to a range (a rate
 * limit) or an entry that does not match its CRC-32 is a LinkError; the library is never touched.
 */
export async function checkLinkIncremental(
  url: string,
  state: LinkState,
  manifest: Manifest,
  dir: Dir,
  onProgress: (read: number, total: number) => void,
): Promise<Download> {
  const { response: head, target } = await openLink(url, state, {
    ...conditional(state),
    Range: `bytes=-${TAIL_BYTES}`,
  });
  if (head.status === 304) {
    discard(head);
    return { kind: 'not_modified', target };
  }
  if (head.status === 200) return saveZip(head, target, dir, onProgress);
  if (head.status !== 206) {
    discard(head);
    throw new LinkError('http', `HTTP ${head.status}`);
  }
  const size = totalSize(head.headers.get('Content-Range'));
  const etag = head.headers.get('ETag');
  const lastModified = head.headers.get('Last-Modified');
  const tail = await readAtMost(head, TAIL_BYTES);
  const full = async () => {
    const response = await linkFetch(target, {});
    if (!response.ok) {
      discard(response);
      throw new LinkError('http', `HTTP ${response.status}`);
    }
    return saveZip(response, target, dir, onProgress);
  };
  // A weak ETag (`W/"…"`, as a proxy marks a changed response) never matches `If-Range`: the date does.
  const validator = etag !== null && !etag.startsWith('W/') ? etag : lastModified;
  if (size === null || size <= 0 || validator === null) return full();
  const end = findEndRecord(tail);
  // The central directory ends where the end record starts: no bytes before the ZIP, none between.
  if (
    end === null ||
    end.cdOffset + end.cdSize !== size - END_SIZE - end.comment ||
    end.cdSize > MAX_CD_BYTES
  ) {
    return full();
  }

  /** Asks for [span] while the file is still [validator]; a `200` is the whole new ZIP, saved and thrown. */
  const range = async ([first, last]: [number, number]): Promise<Response> => {
    const response = await linkFetch(target, {
      Range: `bytes=${first}-${last}`,
      'If-Range': validator,
    });
    if (response.status === 206) return response;
    if (response.status === 200)
      throw new WholeFile(await saveZip(response, target, dir, onProgress));
    discard(response);
    throw new LinkError('http', `range answered HTTP ${response.status}`);
  };
  try {
    const patch = await patched(end, size, tail, manifest, dir, range, onProgress);
    return patch === null ? await full() : { ...patch, etag, lastModified, target };
  } catch (error) {
    await dir.remove(PATCH_DIR).catch(() => undefined);
    if (error instanceof WholeFile) return error.download;
    if (isQuotaError(error)) throw new LinkError('no_space');
    throw error;
  }
}

/**
 * The patch for the ZIP whose end record is [end]: reads the central directory (from [tail], or with [range]),
 * compares it with [manifest] and fetches the changed entries into PATCH_DIR; null when a full download is the way.
 */
async function patched(
  end: EndRecord,
  size: number,
  tail: Uint8Array,
  manifest: Manifest,
  dir: Dir,
  range: (span: [number, number]) => Promise<Response>,
  onProgress: (read: number, total: number) => void,
): Promise<Omit<Patched, 'etag' | 'lastModified' | 'target'> | null> {
  const tailStart = size - tail.length;
  const cd =
    end.cdOffset >= tailStart
      ? tail.subarray(end.cdOffset - tailStart, end.cdOffset - tailStart + end.cdSize)
      : await readAtMost(await range([end.cdOffset, end.cdOffset + end.cdSize - 1]), end.cdSize);
  const entries = parseCentralDirectory(cd, end.entries, 'utf8');
  if (entries === null) return null;
  // Every entry has its own local header, before the central directory.
  const offsets = new Set(entries.map((e) => e.localOffset));
  if (offsets.size !== entries.length || entries.some((e) => e.localOffset >= end.cdOffset)) {
    return null;
  }
  const kept = entries
    .filter((e) => keep(e.name))
    .map((entry) => ({ entry, path: libraryPath(entry.name) }));
  // A ZIP without PDFs would empty the library; the full import refuses it instead.
  if (!kept.some(({ path }) => path.toLowerCase().endsWith('.pdf'))) return null;
  const known = new Map(manifest.files.map((f) => [f.path, f]));
  const changed = kept.filter(({ entry, path }) => {
    const file = known.get(path);
    return file === undefined || file.size !== entry.size || file.crc32 !== entry.crc;
  });
  const names = new Set(kept.map(({ path }) => path));
  const removed = manifest.files
    .map((f) => f.path)
    .filter((path) => !names.has(path))
    .sort();
  await dir.remove(PATCH_DIR);
  const result = {
    kind: 'patched' as const,
    dir: PATCH_DIR,
    changed: changed.map((c) => c.entry),
    removed,
  };
  if (changed.length === 0) return result;
  if (changed.some(({ entry }) => entry.method !== 0 && entry.method !== 8)) return null;
  const spans = dataSpans(result.changed, entries, end.cdOffset);
  const total = spans.reduce((sum, [first, last]) => sum + last - first + 1, 0);
  if (total > size * FULL_DOWNLOAD_SHARE) return null;
  const needed = changed.reduce((sum, { entry }) => sum + entry.size, 0);
  if ((await dir.free()) - needed < SPARE_BYTES) throw new LinkError('no_space');
  const toRead = changed.reduce((sum, { entry }) => sum + entry.compressedSize, 0);
  let read = 0;
  for (const span of spans) {
    const [first, last] = span;
    const data = new Blob([(await readAtMost(await range(span), last - first + 1)) as BlobPart]);
    for (const { entry, path } of changed) {
      if (entry.localOffset < span[0] || entry.localOffset > span[1]) continue;
      let bytes: Uint8Array;
      try {
        bytes = await readEntry(data, { ...entry, localOffset: entry.localOffset - span[0] });
      } catch (error) {
        if (error instanceof ZipError) throw new LinkError('http', error.message);
        throw error;
      }
      await dir.write(`${PATCH_DIR}/${path}`, bytes);
      read += entry.compressedSize;
      onProgress(read, toRead);
    }
  }
  return result;
}

/** Whether to ask the server now: always when the user asked, else at most hourly and only off mobile data. */
export function shouldCheck(manual: boolean, now: number, checkedAt: number): boolean {
  const connection = (navigator as { connection?: { type?: string; saveData?: boolean } })
    .connection;
  const metered = connection?.type === 'cellular' || connection?.saveData === true;
  return manual || (!metered && now - checkedAt >= CHECK_INTERVAL_MS);
}
