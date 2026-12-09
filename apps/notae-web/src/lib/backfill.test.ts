import { expect, test, vi } from 'vitest';
import samplesUrl from '../../../../docs/store/notae-samples.zip?url';
import { readDirectory, readEntry } from '../worker/zip';
import { runBackfill, type BackfillDeps } from './backfill';
import type { Backfill } from './core/types';
import { openPdf, pageText, setupPdfjs } from './pdf';

setupPdfjs();

const k = 'a'.repeat(64);
const PATH = '04 - Silent Night.pdf';

async function samplePdf(name: string): Promise<Uint8Array> {
  const samples = await (await fetch(samplesUrl)).blob();
  const entry = (await readDirectory(samples)).entries.find((e) => e.name === name);
  if (entry === undefined) throw new Error(`no ${name} in the samples`);
  return readEntry(samples, entry);
}

/** The width in a PNG's IHDR chunk. */
const pngWidth = (png: Uint8Array) =>
  new DataView(png.buffer, png.byteOffset, png.byteLength).getUint32(16);

function fakeStore(overrides: Partial<BackfillDeps> = {}) {
  const stored = {
    texts: [] as [string, string][],
    pngs: [] as Uint8Array[],
    tried: [] as string[],
  };
  const deps: BackfillDeps = {
    readFile: async () => null,
    open: async (path) => openPdf(await samplePdf(path)),
    storeTexts: (t) => stored.texts.push(...t),
    storeThumbnail: (_key, png) => stored.pngs.push(png),
    tried: (keys) => stored.tried.push(...keys),
    paused: () => false,
    ...overrides,
  };
  return { stored, deps };
}

const item = (needs_text: boolean, needs_thumbnail: boolean): Backfill => ({
  note_key: k,
  relative_path: PATH,
  needs_text,
  needs_thumbnail,
});

const signal = new AbortController().signal;

test('extracts text and renders a 400 px PNG', async () => {
  const { stored, deps } = fakeStore();
  await runBackfill([item(true, true)], deps, signal);
  expect(stored.texts[0]![1]).toMatch(/Silent/i);
  expect(pngWidth(stored.pngs[0]!)).toBe(400);
  expect(stored.tried).toEqual([k]);
});

test('a sidecar thumbnail is used without rendering', async () => {
  const sidecar = new Uint8Array([137, 80, 78, 71, 1, 2, 3]);
  const readFile = vi.fn(async (path: string) =>
    path === `.notae/thumbnails/${k}.png` ? sidecar : null,
  );
  const open = vi.fn<BackfillDeps['open']>();
  const { stored, deps } = fakeStore({ readFile, open });
  await runBackfill([item(false, true)], deps, signal);
  expect(stored.pngs).toEqual([sidecar]);
  expect(open).not.toHaveBeenCalled();
  expect(stored.tried).toEqual([k]);
});

test('a broken PDF is tried once and does not throw', async () => {
  const warn = vi.spyOn(console, 'warn').mockImplementation(() => {});
  const open = vi.fn(async () => {
    throw new Error('broken');
  });
  const { stored, deps } = fakeStore({ open });
  await runBackfill([item(true, true)], deps, signal);
  expect(open).toHaveBeenCalledTimes(1);
  expect(stored.tried).toEqual([k]);
  expect(stored.texts).toEqual([]);
  expect(stored.pngs).toEqual([]);
  warn.mockRestore();
});

test('a score gone with a replaced library is not marked tried', async () => {
  const warn = vi.spyOn(console, 'warn').mockImplementation(() => {});
  const open = vi.fn(async () => {
    throw new DOMException('gone', 'NotFoundError');
  });
  const { stored, deps } = fakeStore({ open });
  await runBackfill([item(true, true)], deps, signal);
  expect(open).toHaveBeenCalledTimes(1);
  expect(stored.tried).toEqual([]);
  warn.mockRestore();
});

test('waits while paused', async () => {
  let ticks = 0;
  const { stored, deps } = fakeStore({
    paused: () => {
      if (ticks < 3) expect(stored.pngs.length + stored.texts.length).toBe(0);
      return ticks++ < 3;
    },
  });
  await runBackfill([item(true, true)], deps, signal);
  expect(ticks).toBe(4);
  expect(stored.pngs).toHaveLength(1);
  expect(stored.texts).toHaveLength(1);
});

test('texts go to the core ten at a time, each with its keys tried', async () => {
  const keys = Array.from({ length: 12 }, (_, i) => i.toString(16).padStart(64, '0'));
  const calls: string[] = [];
  const pdf = await samplePdf(PATH);
  const { deps } = fakeStore({
    // pdf.js takes the bytes it is given.
    open: async () => openPdf(pdf.slice()),
    storeTexts: (t) => calls.push(`texts ${t.length}`),
    tried: (tried) => calls.push(`tried ${tried.length}`),
  });
  const items = keys.map((note_key) => ({ ...item(true, false), note_key }));
  await runBackfill(items, deps, signal);
  expect(calls).toEqual(['texts 10', 'tried 10', 'texts 2', 'tried 2']);
});

/** A one-page PDF that opens only with a password (qpdf --encrypt, AES-256). */
const LOCKED_PDF =
  'JVBERi0xLjcKJb/3ov4KMSAwIG9iago8PCAvRXh0ZW5zaW9ucyA8PCAvQURCRSA8PCAvQmFzZVZl' +
  'cnNpb24gLzEuNyAvRXh0ZW5zaW9uTGV2ZWwgOCA+PiA+PiAvUGFnZXMgMiAwIFIgL1R5cGUgL0Nh' +
  'dGFsb2cgPj4KZW5kb2JqCjIgMCBvYmoKPDwgL0NvdW50IDEgL0tpZHMgWyAzIDAgUiBdIC9UeXBl' +
  'IC9QYWdlcyA+PgplbmRvYmoKMyAwIG9iago8PCAvTWVkaWFCb3ggWyAwIDAgMjAwIDIwMCBdIC9Q' +
  'YXJlbnQgMiAwIFIgL1R5cGUgL1BhZ2UgPj4KZW5kb2JqCjQgMCBvYmoKPDwgL0NGIDw8IC9TdGRD' +
  'RiA8PCAvQXV0aEV2ZW50IC9Eb2NPcGVuIC9DRk0gL0FFU1YzIC9MZW5ndGggMzIgPj4gPj4gL0Zp' +
  'bHRlciAvU3RhbmRhcmQgL0xlbmd0aCAyNTYgL08gPGZlZmU4N2QwZWU2NDIyODcxNzM0NGZjNDdl' +
  'ZDhkYTJmMGRjOTA2Y2FlMjFjYWIzMWJmZmFlMDk4MTBjODMyMjc2ZjU5OTdhNWE3OTM4NDFlMjAw' +
  'MjM0YjQwMGNmNWZjOT4gL09FIDxkOGMyNDFiNjU5ZThlOTJjYjRlNGZlNzIwNjJmMWFhODhhN2Nj' +
  'ZWI4MTUyOTA5NDZlODNkNWE1OGZjOTNmMGIxPiAvUCAtNCAvUGVybXMgPDc5MTdkNTZiNmMzYjkw' +
  'Njg5M2Y0MGQ4NTU4YjRmMzBkPiAvUiA2IC9TdG1GIC9TdGRDRiAvU3RyRiAvU3RkQ0YgL1UgPDM1' +
  'ODVhZmFkOTM2ZjkzZjdlMDAwODM2ODE5NGZmODYyM2FmNWU1NzEwMGZhOTQ0NWFjMTc4MTI2NjZi' +
  'MWYzMzhlYjJjMmQ3OWViZTVjNTJjZTBjYTlkMDhjYTBhNmJiMj4gL1VFIDw5MmU5Zjk3OWQ3ZDRl' +
  'NDVlN2NlZjQ3ODQ2Y2JlMWUwZGY2MjFmYjc4NmZhZTdlMDFiOGFiZTk1Y2Y1ZGQyYTQxPiAvViA1' +
  'ID4+CmVuZG9iagp4cmVmCjAgNQowMDAwMDAwMDAwIDY1NTM1IGYgCjAwMDAwMDAwMTUgMDAwMDAg' +
  'biAKMDAwMDAwMDEzMCAwMDAwMCBuIAowMDAwMDAwMTg5IDAwMDAwIG4gCjAwMDAwMDAyNjIgMDAw' +
  'MDAgbiAKdHJhaWxlciA8PCAvUm9vdCAxIDAgUiAvU2l6ZSA1IC9JRCBbPDMxNDE1OTI2NTM1ODk3' +
  'OTMyMzg0NjI2NDMzODMyNzk1PjwzMTQxNTkyNjUzNTg5NzkzMjM4NDYyNjQzMzgzMjc5NT5dIC9F' +
  'bmNyeXB0IDQgMCBSID4+CnN0YXJ0eHJlZgo4MDkKJSVFT0YK';

/** Counts the Web Workers started meanwhile that are not terminated yet. */
function trackWorkers() {
  const running = new Set<Worker>();
  const Original = globalThis.Worker;
  globalThis.Worker = class extends Original {
    constructor(...args: ConstructorParameters<typeof Worker>) {
      super(...args);
      running.add(this);
    }
    terminate(): void {
      running.delete(this);
      super.terminate();
    }
  };
  return { running, restore: () => (globalThis.Worker = Original) };
}

test('a PDF that cannot be opened is tried once and its pdf.js worker is closed', async () => {
  const warn = vi.spyOn(console, 'warn').mockImplementation(() => {});
  const workers = trackWorkers();
  try {
    const files: Record<string, Uint8Array> = {
      garbage: new TextEncoder().encode('not a PDF at all'),
      locked: Uint8Array.from(atob(LOCKED_PDF), (c) => c.charCodeAt(0)),
    };
    const keys = ['b'.repeat(64), 'c'.repeat(64)];
    const { stored, deps } = fakeStore({ open: async (path) => openPdf(files[path]!) });
    const items = Object.keys(files).map((path, i) => ({
      ...item(true, true),
      note_key: keys[i]!,
      relative_path: path,
    }));
    await runBackfill(items, deps, signal);
    expect(stored.tried).toEqual(keys);
    expect(stored.texts).toEqual([]);
    expect(stored.pngs).toEqual([]);
    expect(warn).toHaveBeenCalledTimes(2);
    await expect.poll(() => workers.running.size).toBe(0);
  } finally {
    workers.restore();
    warn.mockRestore();
  }
});

test('page text leaves out empty items, as Android does', async () => {
  const page = (strs: string[]) => ({
    getTextContent: async () => ({ items: strs.map((str) => ({ str })) }),
    cleanup: () => true,
  });
  const pages = [page(['Silent', '', 'night']), page(['', 'holy'])];
  const doc = { numPages: 2, getPage: async (n: number) => pages[n - 1] };
  expect(await pageText(doc as unknown as Parameters<typeof pageText>[0])).toBe(
    'Silent night\nholy',
  );
});
