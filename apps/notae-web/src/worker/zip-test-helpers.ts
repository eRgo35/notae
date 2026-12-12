// Builds small ZIPs for the tests of zip.ts; only tests import it.
import { crc32 } from './zip';

export type TestEntry = { name: string | Uint8Array; data: string | Uint8Array };

export type ZipOptions = {
  /** Sets general-purpose bit 11 (names in UTF-8); on by default. */
  utf8Flag?: boolean;
  /** 0 stored (default), 8 deflated. */
  method?: 0 | 8;
  /** Sizes and CRC-32 after the data (bit 3), zero in the local header. */
  dataDescriptor?: boolean;
  comment?: string;
};

/** 2026-12-05 12:34:56 in DOS date and time. */
export const DOS_DATE = (46 << 9) | (12 << 5) | 5;
export const DOS_TIME = (12 << 11) | (34 << 5) | 28;

const bytes = (value: string | Uint8Array) =>
  typeof value === 'string' ? new TextEncoder().encode(value) : value;

async function deflateRaw(data: Uint8Array): Promise<Uint8Array> {
  const stream = new Blob([data as BlobPart])
    .stream()
    .pipeThrough(new CompressionStream('deflate-raw'));
  return new Uint8Array(await new Response(stream).arrayBuffer());
}

class Writer {
  private parts: number[] = [];
  get length() {
    return this.parts.length;
  }
  u16(value: number) {
    this.parts.push(value & 0xff, (value >>> 8) & 0xff);
  }
  u32(value: number) {
    this.u16(value & 0xffff);
    this.u16(value >>> 16);
  }
  put(data: Uint8Array) {
    for (const b of data) this.parts.push(b);
  }
  done() {
    return new Uint8Array(this.parts);
  }
}

/** A ZIP of [entries], all written with the same [options]. */
export async function makeZip(entries: TestEntry[], options: ZipOptions = {}): Promise<Uint8Array> {
  const { utf8Flag = true, method = 0, dataDescriptor = false, comment = '' } = options;
  const flags = (utf8Flag ? 0x800 : 0) | (dataDescriptor ? 0x8 : 0);
  const out = new Writer();
  const central = new Writer();
  for (const entry of entries) {
    const name = bytes(entry.name);
    const data = bytes(entry.data);
    const packed = method === 8 ? await deflateRaw(data) : data;
    const crc = crc32(data);
    const offset = out.length;
    out.u32(0x04034b50);
    out.u16(20);
    out.u16(flags);
    out.u16(method);
    out.u16(DOS_TIME);
    out.u16(DOS_DATE);
    out.u32(dataDescriptor ? 0 : crc);
    out.u32(dataDescriptor ? 0 : packed.length);
    out.u32(dataDescriptor ? 0 : data.length);
    out.u16(name.length);
    out.u16(0);
    out.put(name);
    out.put(packed);
    if (dataDescriptor) {
      out.u32(0x08074b50);
      out.u32(crc);
      out.u32(packed.length);
      out.u32(data.length);
    }
    central.u32(0x02014b50);
    central.u16(20);
    central.u16(20);
    central.u16(flags);
    central.u16(method);
    central.u16(DOS_TIME);
    central.u16(DOS_DATE);
    central.u32(crc);
    central.u32(packed.length);
    central.u32(data.length);
    central.u16(name.length);
    central.u16(0);
    central.u16(0);
    central.u16(0);
    central.u16(0);
    central.u32(0);
    central.u32(offset);
    central.put(name);
  }
  const cdOffset = out.length;
  const cd = central.done();
  out.put(cd);
  const commentBytes = bytes(comment);
  out.u32(0x06054b50);
  out.u16(0);
  out.u16(0);
  out.u16(entries.length);
  out.u16(entries.length);
  out.u32(cd.length);
  out.u32(cdOffset);
  out.u16(commentBytes.length);
  out.put(commentBytes);
  return out.done();
}
