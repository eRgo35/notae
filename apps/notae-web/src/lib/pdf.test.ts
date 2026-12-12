import type { PDFDocumentProxy } from 'pdfjs-dist';
import { expect, test } from 'vitest';
import { pageSizes } from './pdf';

test('page sizes come in page order, asked for about a hundred at a time', async () => {
  let waiting = 0;
  let most = 0;
  const asked: number[] = [];
  const doc = {
    numPages: 250,
    getPage: async (number: number) => {
      asked.push(number);
      most = Math.max(most, ++waiting);
      // Later pages answer first.
      await new Promise((resolve) => setTimeout(resolve, number % 2 === 0 ? 1 : 5));
      waiting--;
      return { getViewport: () => ({ width: 520, height: number }) };
    },
  } as unknown as PDFDocumentProxy;
  const sizes = await pageSizes(doc);
  const pages = Array.from({ length: 250 }, (_, index) => index + 1);
  expect(sizes).toEqual(pages.map((h) => ({ w: 520, h })));
  expect(asked).toEqual(pages);
  expect(most).toBe(100);
});
