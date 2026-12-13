import { expect, test } from 'vitest';
import type { Effect } from './core/types';
import { exportFile, shareSet } from './share';

const effect: Effect & { type: 'ShareSet' } = {
  type: 'ShareSet',
  file_name: 'Advent.notae-set',
  json: '{"notae":"set"}',
  text: 'Advent\n1. Kyrie',
};

test('a browser that shares files gets the file and the list', async () => {
  const shared: ShareData[] = [];
  const saved: File[] = [];
  const how = await shareSet(
    effect,
    { canShare: () => true, share: async (data) => void shared.push(data!) },
    (file) => saved.push(file),
  );
  expect(how).toBe('shared');
  expect(shared[0]!.text).toBe('Advent\n1. Kyrie');
  expect(shared[0]!.files![0]!.name).toBe('Advent.notae-set');
  expect(await shared[0]!.files![0]!.text()).toBe('{"notae":"set"}');
  expect(saved).toEqual([]);
});

test('without file sharing, or when the browser refuses, the file is downloaded', async () => {
  const saved: File[] = [];
  expect(await shareSet(effect, {}, (file) => saved.push(file))).toBe('downloaded');
  const refused = {
    canShare: () => true,
    share: async () => {
      throw new DOMException('no tap', 'NotAllowedError');
    },
  };
  expect(await shareSet(effect, refused, (file) => saved.push(file))).toBe('downloaded');
  expect(saved.map((file) => file.name)).toEqual(['Advent.notae-set', 'Advent.notae-set']);
});

test('closing the share sheet downloads nothing', async () => {
  const saved: File[] = [];
  const closed = {
    canShare: () => true,
    share: async () => {
      throw new DOMException('closed', 'AbortError');
    },
  };
  expect(await shareSet(effect, closed, (file) => saved.push(file))).toBe('cancelled');
  expect(saved).toEqual([]);
});

test('the export file has the suggested name', async () => {
  const file = exportFile({ type: 'WriteExport', suggested_name: 'notae-sets.json', json: '{}' });
  expect(file.name).toBe('notae-sets.json');
  expect(await file.text()).toBe('{}');
});
