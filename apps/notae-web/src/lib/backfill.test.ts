import { expect, test, vi } from 'vitest';
import samplesUrl from '../../../../docs/store/notae-samples.zip?url';
import { readDirectory, readEntry } from '../worker/zip';
import { runBackfill, type BackfillDeps } from './backfill';
import type { Backfill } from './core/types';
import { openPdf, setupPdfjs } from './pdf';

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
