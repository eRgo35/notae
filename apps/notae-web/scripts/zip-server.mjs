// A ZIP server for the link tests, on node:http only. It answers on 127.0.0.1 and localhost at
// ZIP_SERVER_PORT (default 8787), as files.c2yz.com and czyz.icu do where it matters:
//   PUT  /__zip/<name>    stores the body as <name>
//   GET  /<name>          serves it with a strong ETag, Last-Modified, Accept-Ranges, one range,
//                         If-Range, If-None-Match and If-Modified-Since; with REQUIRE_KEY set, a
//                         missing or wrong X-Notae-Key gets an empty 404
//                         ?noranges  ignores Range      ?weak            a weak ETag
//                         ?limit=N   429 after N GETs   ?nolength        chunked, no Content-Length
//                         ?hide=content-range           Content-Range not exposed to the page
//   GET  /redirect?to=<url>  302 to <url> (a short link)
//   GET  /__log           the GETs so far: [{ host, path, range, key }]
// CORS echoes an Origin that is `null` (sent after a cross-origin redirect) or a loopback page.
// Run directly (Playwright's webServer) or as Vitest's globalSetup (setup/teardown).
import { createHash } from 'node:crypto';
import { createServer } from 'node:http';
import { pathToFileURL } from 'node:url';

const KEY_HEADER = 'x-notae-key';
const EXPOSED = ['ETag', 'Last-Modified', 'Content-Length', 'Content-Range', 'Accept-Ranges'];

/** @type {Map<string, { body: Buffer, etag: string, modified: number }>} */
const files = new Map();
/** @type {{ host: string, path: string, range: string | null, key: boolean }[]} */
const log = [];
/** GETs per path and query since the last PUT, for ?limit. */
const counts = new Map();
let lastModified = 0;

/** @param {import('node:http').IncomingMessage} req @param {import('node:http').ServerResponse} res */
function cors(req, res) {
  const origin = req.headers.origin;
  if (
    origin === 'null' ||
    /^http:\/\/(127\.0\.0\.1|localhost|\[::1\])(:\d+)?$/.test(origin ?? '')
  ) {
    res.setHeader('Access-Control-Allow-Origin', origin ?? '');
    res.setHeader('Vary', 'Origin');
  }
}

/** @param {import('node:http').IncomingMessage} req */
async function body(req) {
  const chunks = [];
  for await (const chunk of req) chunks.push(chunk);
  return Buffer.concat(chunks);
}

/** @param {import('node:http').IncomingMessage} req @param {import('node:http').ServerResponse} res */
async function handle(req, res) {
  cors(req, res);
  const url = new URL(req.url ?? '/', 'http://server');
  if (req.method === 'OPTIONS') {
    res.setHeader('Access-Control-Allow-Methods', 'GET, HEAD, PUT, OPTIONS');
    res.setHeader(
      'Access-Control-Allow-Headers',
      'X-Notae-Key, Range, If-Range, If-None-Match, If-Modified-Since, Content-Type',
    );
    res.setHeader('Access-Control-Max-Age', '600');
    res.writeHead(204).end();
    return;
  }
  if (req.method === 'PUT' && url.pathname.startsWith('/__zip/')) {
    const data = await body(req);
    // Strictly later each time: Last-Modified has whole seconds.
    lastModified = Math.max(Math.floor(Date.now() / 1000) * 1000, lastModified + 1000);
    const etag = `"${createHash('sha256').update(data).digest('hex').slice(0, 32)}"`;
    files.set(decodeURIComponent(url.pathname.slice('/__zip/'.length)), {
      body: data,
      etag,
      modified: lastModified,
    });
    counts.clear();
    res.writeHead(204).end();
    return;
  }
  if (req.method !== 'GET' && req.method !== 'HEAD') {
    res.writeHead(405).end();
    return;
  }
  if (url.pathname === '/__log') {
    res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify(log));
    return;
  }
  const host = (req.headers.host ?? '').replace(/:\d+$/, '');
  const key = req.headers[KEY_HEADER];
  log.push({ host, path: url.pathname, range: req.headers.range ?? null, key: key !== undefined });
  if (url.pathname === '/redirect') {
    res.writeHead(302, { Location: url.searchParams.get('to') ?? '/' }).end();
    return;
  }
  const file = files.get(decodeURIComponent(url.pathname.slice(1)));
  const required = process.env.REQUIRE_KEY;
  if (file === undefined || (required && key !== required)) {
    res.writeHead(404).end();
    return;
  }
  const counted = (counts.get(req.url) ?? 0) + 1;
  counts.set(req.url, counted);
  const limit = url.searchParams.get('limit');
  if (limit !== null && counted > Number(limit)) {
    res.writeHead(429).end();
    return;
  }
  serve(req, res, file, url.searchParams);
}

/**
 * @param {import('node:http').IncomingMessage} req @param {import('node:http').ServerResponse} res
 * @param {{ body: Buffer, etag: string, modified: number }} file @param {URLSearchParams} modes
 */
function serve(req, res, file, modes) {
  const ranges = !modes.has('noranges');
  const etag = modes.has('weak') ? `W/${file.etag}` : file.etag;
  const modified = new Date(file.modified).toUTCString();
  const exposed = EXPOSED.filter((h) => h.toLowerCase() !== modes.get('hide'));
  res.setHeader('Access-Control-Expose-Headers', exposed.join(', '));
  res.setHeader('Content-Type', 'application/zip');
  res.setHeader('ETag', etag);
  res.setHeader('Last-Modified', modified);
  if (ranges) res.setHeader('Accept-Ranges', 'bytes');

  const noneMatch = req.headers['if-none-match'];
  const since = req.headers['if-modified-since'];
  const unchanged =
    noneMatch !== undefined
      ? noneMatch.split(',').some((tag) => tag.trim().replace(/^W\//, '') === file.etag)
      : since !== undefined && Date.parse(since) >= file.modified;
  if (unchanged) {
    res.writeHead(304).end();
    return;
  }

  const size = file.body.length;
  const range = ranges ? parseRange(req.headers.range, size) : null;
  const ifRange = req.headers['if-range'];
  // If-Range: a strong ETag or the exact date; anything else gets the whole file.
  const current = ifRange === undefined || ifRange === file.etag || ifRange === modified;
  if (range === 'unsatisfiable') {
    res.writeHead(416, { 'Content-Range': `bytes */${size}` }).end();
    return;
  }
  if (range !== null && current) {
    const [first, last] = range;
    res.setHeader('Content-Range', `bytes ${first}-${last}/${size}`);
    send(res, 206, file.body.subarray(first, last + 1), modes, req.method === 'HEAD');
    return;
  }
  send(res, 200, file.body, modes, req.method === 'HEAD');
}

/** @param {import('node:http').ServerResponse} res @param {number} status @param {Buffer} data @param {URLSearchParams} modes @param {boolean} head */
function send(res, status, data, modes, head) {
  if (modes.has('nolength')) {
    res.writeHead(status);
    if (head) {
      res.end();
      return;
    }
    // Two writes: Node then sends the body chunked, without Content-Length.
    const half = Math.floor(data.length / 2);
    res.write(data.subarray(0, half));
    res.end(data.subarray(half));
    return;
  }
  res.writeHead(status, { 'Content-Length': String(data.length) });
  res.end(head ? undefined : data);
}

/**
 * One `bytes=a-b`, `bytes=a-` or `bytes=-n` range of a [size]-byte file; null for none or several.
 * @param {string | undefined} header @param {number} size
 * @returns {[number, number] | 'unsatisfiable' | null}
 */
function parseRange(header, size) {
  const match = /^bytes=(\d*)-(\d*)$/.exec(header?.trim() ?? '');
  if (!match || (match[1] === '' && match[2] === '')) return null;
  if (match[1] === '') {
    const n = Number(match[2]);
    return n === 0 ? 'unsatisfiable' : [Math.max(0, size - n), size - 1];
  }
  const first = Number(match[1]);
  const last = match[2] === '' ? size - 1 : Math.min(Number(match[2]), size - 1);
  return first > last || first >= size ? 'unsatisfiable' : [first, last];
}

/** @type {import('node:http').Server[]} */
let servers = [];

export async function setup() {
  const port = Number(process.env.ZIP_SERVER_PORT ?? 8787);
  const listen = (/** @type {string} */ address) =>
    new Promise((resolve, reject) => {
      const server = createServer((req, res) => {
        handle(req, res).catch((error) => {
          console.error('zip-server:', error);
          if (!res.headersSent) res.writeHead(500);
          res.end();
        });
      });
      server.once('error', reject);
      server.listen(port, address, () => {
        servers.push(server);
        resolve(undefined);
      });
    });
  await listen('127.0.0.1');
  // localhost is ::1 too where the machine has IPv6 loopback.
  await listen('::1').catch((error) => {
    if (error.code !== 'EADDRNOTAVAIL' && error.code !== 'EAFNOSUPPORT') throw error;
  });
}

export async function teardown() {
  await Promise.all(
    servers.map((s) => {
      const closed = new Promise((resolve) => s.close(resolve));
      s.closeAllConnections();
      return closed;
    }),
  );
  servers = [];
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) {
  await setup();
  console.log(`zip-server on http://127.0.0.1:${process.env.ZIP_SERVER_PORT ?? 8787}`);
}
