import { expect, test } from 'vitest';
import { barAt, barPlace, joinBarMaps, parseBarMap } from './bar-map';

const MAP = {
  lines: [
    [],
    [
      { bar: 1, from: 0.05, to: 0.3 },
      { bar: 2, from: 0.3, to: 0.6 },
      { bar: 3, from: 0.6, to: 1 },
    ],
    [
      { bar: 3, from: 0.04, to: 0.2 },
      { bar: 4, from: 0.2, to: 0.9 },
    ],
  ],
};
const map = parseBarMap(JSON.stringify(MAP))!;

test('a bar map is read as its lines of bars', () => {
  expect(map).toEqual(MAP.lines);
});

test('a missing, malformed or wrongly shaped bar map is no bar map', () => {
  for (const text of [
    '',
    'not json',
    'null',
    '[]',
    '{}',
    '{"lines": 3}',
    '{"lines": [3]}',
    '{"lines": [[{"bar": 1, "from": 0}]]}',
    '{"lines": [[{"bar": "1", "from": 0, "to": 1}]]}',
    '{"lines": [[{"bar": 0, "from": 0, "to": 1}]]}',
    '{"lines": [[{"bar": 1.5, "from": 0, "to": 1}]]}',
    '{"lines": [[null]]}',
  ])
    expect(parseBarMap(text), text).toBeNull();
});

test('a tap is on the bar whose span holds it', () => {
  expect(barAt(map, 1, 0.1)).toBe(1);
  expect(barAt(map, 1, 0.45)).toBe(2);
  expect(barAt(map, 1, 0.99)).toBe(3);
  expect(barAt(map, 2, 0.5)).toBe(4);
});

test('a tap beside every bar of a line is on the nearest', () => {
  expect(barAt(map, 1, 0.01)).toBe(1);
  expect(barAt(map, 2, 0.95)).toBe(4);
  expect(barAt(map, 2, -0.2)).toBe(3);
});

test('a line without bars, or no line, has no bar', () => {
  expect(barAt(map, 0, 0.5)).toBeNull();
  expect(barAt(map, 3, 0.5)).toBeNull();
  expect(barAt(map, -1, 0.5)).toBeNull();
});

test("a bar's place is its span on the first line that holds it", () => {
  expect(barPlace(map, 1)).toEqual({ line: 1, from: 0.05, to: 0.3 });
  expect(barPlace(map, 3)).toEqual({ line: 1, from: 0.6, to: 1 });
  expect(barPlace(map, 4)).toEqual({ line: 2, from: 0.2, to: 0.9 });
  expect(barPlace(map, 9)).toBeNull();
});

test('the bar maps of drawings one after another are one', () => {
  const map = [[{ bar: 1, from: 0, to: 1 }]];
  expect(
    joinBarMaps([
      { map: null, count: 2 },
      { map, count: 1 },
    ]),
  ).toEqual([[], [], map[0]]);
  expect(joinBarMaps([{ map: null, count: 2 }])).toBeNull();
});
