// Where the bars of a modern drawing are, line by line (`modern-<width>.bars.json`, docs/package-format.md "Bar maps"):
// a tap on a line turned into a bar, and a bar into its place, for the notes on bars. Viewer geometry, like the choice
// of drawing width in viewer-math.ts.

/** A bar on a line: its number through the whole drawing, and where it starts and ends as parts of the line's width. */
export type BarSpan = { bar: number; from: number; to: number };
/** Each line's bars, left to right; a line of words has none. */
export type BarMap = BarSpan[][];

const isSpan = (value: unknown): value is BarSpan => {
  if (typeof value !== 'object' || value === null) return false;
  const { bar, from, to } = value as Record<string, unknown>;
  return (
    Number.isInteger(bar) && (bar as number) >= 1 && Number.isFinite(from) && Number.isFinite(to)
  );
};

/** The bar map in [text], or null when it is not one: a malformed file is no bar map, never an error. */
export function parseBarMap(text: string): BarMap | null {
  let value: unknown;
  try {
    value = JSON.parse(text);
  } catch {
    return null;
  }
  if (typeof value !== 'object' || value === null) return null;
  const { lines } = value as { lines?: unknown };
  if (!Array.isArray(lines)) return null;
  if (!lines.every((line) => Array.isArray(line) && line.every(isSpan))) return null;
  return (lines as BarSpan[][]).map((line) => line.map(({ bar, from, to }) => ({ bar, from, to })));
}

/**
 * The bar at [x] (a part of the line's width) on line [line], from 0: the one whose span holds it, else the nearest on
 * that line; null on a line without bars.
 */
export function barAt(map: BarMap, line: number, x: number): number | null {
  const bars = map[line] ?? [];
  let nearest: BarSpan | null = null;
  let distance = Infinity;
  for (const span of bars) {
    if (x >= span.from && x <= span.to) return span.bar;
    const off = x < span.from ? span.from - x : x - span.to;
    if (off < distance) {
      distance = off;
      nearest = span;
    }
  }
  return nearest?.bar ?? null;
}

/** The bar maps of drawings shown one after another, each with its lines' count, as one; null when none has one. */
export function joinBarMaps(maps: { map: BarMap | null; count: number }[]): BarMap | null {
  if (maps.every(({ map }) => map === null)) return null;
  return maps.flatMap(({ map, count }) => Array.from({ length: count }, (_, i) => map?.[i] ?? []));
}

/** Where [bar] is: its span on the first line that holds it, or null when no line does. */
export function barPlace(
  map: BarMap,
  bar: number,
): { line: number; from: number; to: number } | null {
  for (const [line, bars] of map.entries()) {
    const span = bars.find((span) => span.bar === bar);
    if (span !== undefined) return { line, from: span.from, to: span.to };
  }
  return null;
}
