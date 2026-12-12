// The link against scripts/zip-server.mjs, which Vitest's globalSetup starts on port 8787.
import { afterEach, expect, test, vi } from 'vitest';
import { MemoryDir } from './dir';
import { applyPatch, unpackZip } from './library';
import {
  checkLinkIncremental,
  DOWNLOAD_FILE,
  downloadLink,
  KEY_HOSTS,
  linkAddress,
  LinkError,
  linkFile,
  linkName,
  PATCH_DIR,
  shouldCheck,
  type Download,
  type LinkState,
} from './link';
import { makeZip, type TestEntry } from './zip-test-helpers';

const P = 8787;
const base = `http://127.0.0.1:${P}`;
const local = `http://localhost:${P}`;
const noop = () => {};

type Logged = { host: string; path: string; range: string | null; key: boolean };

let names = 0;
/** A file name no other test uses. */
const fresh = () => `t${Date.now()}-${names++}.zip`;

const put = async (name: string, bytes: Uint8Array | string) => {
  const response = await fetch(`${base}/__zip/${name}`, {
    method: 'PUT',
    body: typeof bytes === 'string' ? bytes : (bytes as BlobPart),
  });
  expect(response.status).toBe(204);
};

const logged = async () => (await (await fetch(`${base}/__log`)).json()) as Logged[];

/** The requests the server saw while [run] ran. */
async function requests(run: () => Promise<unknown>): Promise<Logged[]> {
  const before = (await logged()).length;
  await run();
  return (await logged()).slice(before);
}

const reason = async (promise: Promise<unknown>) => {
  try {
    await promise;
  } catch (error) {
    if (error instanceof LinkError) return error.reason;
    throw error;
  }
  throw new Error('did not fail');
};

/** [count] scores of [size] bytes each, every one different. */
const scores = (count: number, size = 20_000): TestEntry[] =>
  Array.from({ length: count }, (_, i) => ({
    name: `s${String(i).padStart(2, '0')}.pdf`,
    data: Uint8Array.from({ length: size }, (_, j) => (i * 31 + j * 7) & 0xff),
  }));

const changedScore = (entry: TestEntry): TestEntry => ({
  name: entry.name,
  data: Uint8Array.from(entry.data as Uint8Array, (b) => b ^ 0x5a),
});

/** The ZIP of [entries] served as [name][query], downloaded and unpacked as the library. */
async function library(entries: TestEntry[], query = '') {
  const name = fresh();
  await put(name, await makeZip(entries));
  const url = `${base}/${name}${query}`;
  const dir = new MemoryDir();
  const download = await downloadLink(url, null, dir, noop);
  if (download.kind !== 'fetched') throw new Error(`downloaded: ${download.kind}`);
  const { manifest } = await unpackZip(download.zip, dir);
  const state: LinkState = {
    url,
    target: download.target,
    etag: download.etag,
    lastModified: download.lastModified,
    sha256: download.sha256,
    checkedAt: 0,
  };
  return { name, url, dir, manifest, state };
}

const kind = (download: Download) => download.kind;

afterEach(() => {
  vi.restoreAllMocks();
});

test('test builds send the key to the test server too', () => {
  expect(KEY_HOSTS).toEqual(['files.c2yz.com', 'czyz.icu', '127.0.0.1']);
});

test('a typed link becomes an https address; others are refused', () => {
  expect(linkAddress('  files.c2yz.com/nutki.zip ')).toBe('https://files.c2yz.com/nutki.zip');
  expect(linkAddress('https://czyz.icu/nutki')).toBe('https://czyz.icu/nutki');
  expect(linkAddress('http://example.com/a.zip')).toBeNull();
  expect(linkAddress('ftp://example.com/a.zip')).toBeNull();
  expect(linkAddress('')).toBeNull();
  expect(linkAddress(`${base}/a.zip`)).toBe(`${base}/a.zip`);
});

test("a link's file is its last path part", () => {
  expect(linkFile('https://files.c2yz.com/schola/Nuty%20scholi.ntz?dl=1')).toBe('Nuty scholi.ntz');
  expect(linkFile('https://czyz.icu/nutki/')).toBe('nutki');
  expect(linkFile('https://example.com?f=a.ntz')).toBe('');
});

test('a link is named after its file, or its host', () => {
  expect(linkName('https://files.c2yz.com/schola/Nuty%20scholi.zip')).toBe('Nuty scholi');
  expect(linkName('https://files.c2yz.com/schola/Nuty%20scholi.ntz')).toBe('Nuty scholi');
  expect(linkName('https://files.c2yz.com/schola/SCHOLA.NTZ')).toBe('SCHOLA');
  expect(linkName('https://czyz.icu/nutki')).toBe('nutki');
  expect(linkName('https://files.c2yz.com/')).toBe('files.c2yz.com');
});

test('checks hourly unless asked', () => {
  expect(shouldCheck(true, 1000, 0)).toBe(true);
  expect(shouldCheck(false, 3_599_999, 0)).toBe(false);
  expect(shouldCheck(false, 3_600_000, 0)).toBe(true);
});

test('the key goes only to key hosts', async () => {
  const name = fresh();
  await put(name, await makeZip(scores(1)));
  const d = new MemoryDir();
  const log = await requests(async () => {
    await downloadLink(`${base}/${name}`, null, d, noop);
    await downloadLink(`${local}/${name}`, null, d, noop);
  });
  expect(log.map((r) => [r.host, r.key])).toEqual([
    ['127.0.0.1', true],
    ['localhost', false],
  ]);
});

test('a short link is resolved without the key, then fetched with it', async () => {
  const name = fresh();
  await put(name, await makeZip(scores(1)));
  const target = `${base}/${name}`;
  let download: Download | null = null;
  const log = await requests(async () => {
    download = await downloadLink(
      `${local}/redirect?to=${encodeURIComponent(target)}`,
      null,
      new MemoryDir(),
      noop,
    );
  });
  expect(log.map((r) => [r.host, r.path, r.key])).toEqual([
    ['localhost', '/redirect', false],
    ['127.0.0.1', `/${name}`, false],
    ['127.0.0.1', `/${name}`, true],
  ]);
  expect(download).toMatchObject({ kind: 'fetched', target });
});

test('a short link on a key host is followed without the key to a key host', async () => {
  const name = fresh();
  await put(name, await makeZip(scores(1)));
  const target = `${base}/${name}`;
  let download: Download | null = null;
  const log = await requests(async () => {
    download = await downloadLink(
      `${base}/redirect?to=${encodeURIComponent(target)}`,
      null,
      new MemoryDir(),
      noop,
    );
  });
  expect(log.map((r) => [r.path, r.key])).toEqual([
    ['/redirect', true], // refused: a keyed request never follows a redirect
    ['/redirect', false],
    [`/${name}`, false],
    [`/${name}`, true],
  ]);
  expect(download).toMatchObject({ kind: 'fetched', target });
});

test('a key host that redirects elsewhere never passes the key on', async () => {
  const name = fresh();
  await put(name, await makeZip(scores(1)));
  const url = `${base}/redirect?to=${encodeURIComponent(`${local}/${name}`)}`;
  const log = await requests(async () => {
    expect(await reason(downloadLink(url, null, new MemoryDir(), noop))).toBe('http');
    const state: LinkState = {
      url,
      target: url,
      etag: null,
      lastModified: null,
      sha256: null,
      checkedAt: 0,
    };
    await expect(downloadLink(url, state, new MemoryDir(), noop)).rejects.toBeInstanceOf(LinkError);
  });
  expect(log.some((r) => r.host === 'localhost' && r.key)).toBe(false);
  expect(log.filter((r) => r.key).every((r) => r.host === '127.0.0.1')).toBe(true);
});

test('304 is not modified and downloads nothing', async () => {
  const { url, state } = await library(scores(1));
  const d = new MemoryDir();
  const download = await downloadLink(url, state, d, noop);
  expect(download).toEqual({ kind: 'not_modified', target: url });
  expect(await d.list('')).toEqual([]);
});

test('an HTML page is not a ZIP', async () => {
  const name = `${fresh()}.html`;
  await put(name, '<!doctype html><title>Sign in</title>');
  const d = new MemoryDir();
  expect(await reason(downloadLink(`${base}/${name}`, null, d, noop))).toBe('not_zip');
  expect(await d.list('')).toEqual([]);
});

test('a server error is an HTTP failure', async () => {
  expect(await reason(downloadLink(`${base}/missing.zip`, null, new MemoryDir(), noop))).toBe(
    'http',
  );
});

test('a server that cannot be reached is offline', async () => {
  const url = 'http://127.0.0.1:9/a.zip';
  expect(await reason(downloadLink(url, null, new MemoryDir(), noop))).toBe('offline');
});

test('no Content-Length still downloads, with total -1', async () => {
  const name = fresh();
  const zip = await makeZip(scores(2));
  await put(name, zip);
  const progress: [number, number][] = [];
  const d = new MemoryDir();
  const download = await downloadLink(`${base}/${name}?nolength`, null, d, (read, total) =>
    progress.push([read, total]),
  );
  expect(download.kind).toBe('fetched');
  expect(progress.at(-1)).toEqual([zip.length, -1]);
  expect(await d.read(DOWNLOAD_FILE)).toEqual(zip);
});

test('a download that leaves too little space fails as no_space', async () => {
  const name = fresh();
  await put(name, await makeZip(scores(1)));
  const d = new MemoryDir(1000);
  expect(await reason(downloadLink(`${base}/${name}`, null, d, noop))).toBe('no_space');
  expect(await d.list('')).toEqual([]);
});

test('a rebuilt ZIP with the same contents fetches no score', async () => {
  const entries = scores(5);
  const { name, url, state, manifest, dir } = await library(entries);
  await put(name, await makeZip(entries, { comment: 'rebuilt' }));
  let download: Download | null = null;
  const log = await requests(async () => {
    download = await checkLinkIncremental(url, state, manifest, dir, noop);
  });
  const patch = download as Download | null;
  expect(patch).toMatchObject({ kind: 'patched', changed: [], removed: [] });
  expect(patch?.kind === 'patched' && patch.etag).not.toBe(state.etag);
  expect(log.length).toBeLessThanOrEqual(2);
});

test('one changed score fetches only its bytes', async () => {
  const entries = scores(10);
  const { name, url, state, manifest, dir } = await library(entries);
  const next = entries.map((e, i) => (i === 4 ? changedScore(e) : e));
  const zip = await makeZip(next);
  await put(name, zip);
  let download: Download | null = null;
  const log = await requests(async () => {
    download = await checkLinkIncremental(url, state, manifest, dir, noop);
  });
  if (download === null || kind(download) !== 'patched') throw new Error('not patched');
  const patch = download as Download & { kind: 'patched' };
  expect(patch.changed.map((e) => e.name)).toEqual(['s04.pdf']);
  expect(patch.removed).toEqual([]);
  expect(await dir.read(`${PATCH_DIR}/s04.pdf`)).toEqual(next[4]!.data);
  const data = log
    .map((r) => /^bytes=(\d+)-(\d+)$/.exec(r.range ?? ''))
    .reduce((sum, m) => sum + (m ? Number(m[2]) - Number(m[1]) + 1 : 0), 0);
  expect(data).toBeGreaterThan(0);
  expect(data).toBeLessThan(zip.length * 0.2);
  expect(log.every((r) => r.key)).toBe(true);
});

test('added and removed scores and a changed sidecar', async () => {
  const [a, b, c] = scores(3);
  const { name, url, state, manifest, dir } = await library([
    a!,
    b!,
    { name: '.notae/library.json', data: '{"version":1}' },
  ]);
  await put(
    name,
    await makeZip([a!, c!, { name: '.notae/library.json', data: '{"version":1,"x":2}' }]),
  );
  const download = await checkLinkIncremental(url, state, manifest, dir, noop);
  if (download.kind !== 'patched') throw new Error(`not patched: ${download.kind}`);
  expect(download.changed.map((e) => e.name)).toEqual([c!.name, '.notae/library.json']);
  expect(download.removed).toEqual([b!.name]);
  expect(new TextDecoder().decode((await dir.read(`${PATCH_DIR}/.notae/library.json`))!)).toBe(
    '{"version":1,"x":2}',
  );
});

test('a patch brings new and changed native notation and drops the old', async () => {
  const file = (sha: string, name: string) => `.notae/notation/${sha.repeat(64)}/${name}.pdf`;
  const old = [
    { name: file('a', 'chant'), data: 'old chant' },
    { name: file('b', 'modern'), data: 'gone' },
  ];
  const entries = scores(6);
  const { name, url, dir, manifest, state } = await library([...entries, ...old]);
  await put(
    name,
    await makeZip([
      ...entries,
      { name: file('a', 'chant'), data: 'new chant' },
      { name: file('a', 'modern'), data: 'modern' },
    ]),
  );
  const patch = await checkLinkIncremental(url, state, manifest, dir, noop);
  if (patch.kind !== 'patched') throw new Error(patch.kind);
  const next = await applyPatch(patch, manifest, dir, async () => {});
  const read = async (path: string) => {
    const bytes = await dir.read(`${next.dir}/${path}`);
    return bytes === null ? null : new TextDecoder().decode(bytes);
  };
  expect(await read(file('a', 'chant'))).toBe('new chant');
  expect(await read(file('a', 'modern'))).toBe('modern');
  expect(await read(file('b', 'modern'))).toBeNull();
  expect(next.files.filter((f) => f.path.startsWith('.notae/')).map((f) => f.sha256)).toEqual([
    null,
    null,
  ]);
});

test('a server without ranges falls back to a full download', async () => {
  const entries = scores(5);
  const { name, url, state, manifest, dir } = await library(entries, '?noranges');
  await put(name, await makeZip([changedScore(entries[0]!), ...entries.slice(1)]));
  expect(kind(await checkLinkIncremental(url, state, manifest, dir, noop))).toBe('fetched');
});

test('an If-Range mismatch is the whole new ZIP', async () => {
  const entries = scores(5);
  const { name, url, state, manifest, dir } = await library(entries);
  await put(name, await makeZip([changedScore(entries[0]!), ...entries.slice(1)]));
  const swapped = await makeZip(entries.slice(0, 4));
  const original = globalThis.fetch;
  let calls = 0;
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
    const response = await original(input, init);
    // Between the tail and the first range, the ZIP is replaced.
    if (calls++ === 0) {
      await original(`${base}/__zip/${name}`, { method: 'PUT', body: swapped as BlobPart });
    }
    return response;
  });
  const download = await checkLinkIncremental(url, state, manifest, dir, noop);
  expect(download.kind).toBe('fetched');
  expect(download.kind === 'fetched' && download.zip.size).toBe(swapped.length);
  expect(await dir.list(PATCH_DIR)).toEqual([]);
});

test('a weak ETag uses Last-Modified as the validator', async () => {
  const entries = scores(5);
  const { name, url, state, manifest, dir } = await library(entries, '?weak');
  expect(state.etag).toMatch(/^W\//);
  await put(name, await makeZip([changedScore(entries[0]!), ...entries.slice(1)]));
  const download = await checkLinkIncremental(url, state, manifest, dir, noop);
  expect(download).toMatchObject({ kind: 'patched', removed: [] });
});

test('hidden Content-Range falls back to a full download', async () => {
  const entries = scores(5);
  const { name, url, state, manifest, dir } = await library(entries, '?hide=content-range');
  await put(name, await makeZip([changedScore(entries[0]!), ...entries.slice(1)]));
  expect(kind(await checkLinkIncremental(url, state, manifest, dir, noop))).toBe('fetched');
});

test('more than 60 % changed falls back to a full download', async () => {
  const entries = scores(5);
  const { name, url, state, manifest, dir } = await library(entries);
  await put(name, await makeZip([...entries.slice(0, 4).map(changedScore), entries[4]!]));
  expect(kind(await checkLinkIncremental(url, state, manifest, dir, noop))).toBe('fetched');
});

test('429 on a range fails the check and leaves the library', async () => {
  const entries = scores(5);
  const { name, url, state, manifest, dir } = await library(entries, '?limit=1');
  const before = JSON.stringify(manifest);
  await put(name, await makeZip([changedScore(entries[0]!), ...entries.slice(1)]));
  expect(await reason(checkLinkIncremental(url, state, manifest, dir, noop))).toBe('http');
  expect(JSON.stringify(manifest)).toBe(before);
  expect(await dir.read(`${manifest.dir}/s00.pdf`)).toEqual(entries[0]!.data);
  expect(await dir.list(PATCH_DIR)).toEqual([]);
});

test('the key goes to a key host only over https', async () => {
  const seen: [string, boolean, RequestRedirect | undefined][] = [];
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
    const headers = new Headers(init?.headers);
    seen.push([String(input), headers.has('X-Notae-Key'), init?.redirect]);
    return new Response(null, { status: 404 });
  });
  for (const url of [
    'https://czyz.icu/nutki',
    'http://czyz.icu/nutki',
    'http://files.c2yz.com/a.zip',
  ]) {
    await reason(downloadLink(url, null, new MemoryDir(), noop));
  }
  expect(seen).toEqual([
    ['https://czyz.icu/nutki', true, 'error'],
    ['http://czyz.icu/nutki', false, 'follow'],
    ['http://files.c2yz.com/a.zip', false, 'follow'],
  ]);
});

test('the key goes to a key host only on its own port and without a user', async () => {
  const seen: [string, boolean][] = [];
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
    seen.push([String(input), new Headers(init?.headers).has('X-Notae-Key')]);
    return new Response(null, { status: 404 });
  });
  for (const url of [
    'https://czyz.icu:443/nutki',
    'https://czyz.icu:8443/nutki',
    'https://user@czyz.icu/nutki',
    'https://user:secret@files.c2yz.com/a.zip',
  ]) {
    await reason(downloadLink(url, null, new MemoryDir(), noop));
  }
  expect(seen).toEqual([
    ['https://czyz.icu:443/nutki', true], // 443 is https's own port
    ['https://czyz.icu:8443/nutki', false],
    ['https://user@czyz.icu/nutki', false],
    ['https://user:secret@files.c2yz.com/a.zip', false],
  ]);
});
