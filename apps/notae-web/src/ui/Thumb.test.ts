import { mount, unmount } from 'svelte';
import { afterEach, expect, test, vi } from 'vitest';
import Thumb, { setThumbnailReader } from './Thumb.svelte';

let shown: ReturnType<typeof mount> | null = null;

afterEach(() => {
  if (shown !== null) void unmount(shown);
  shown = null;
  document.body.replaceChildren();
  vi.restoreAllMocks();
});

test('a thumbnail shows once its own picture is decoded, so nothing draws half-decoded', async () => {
  const canvas = document.createElement('canvas');
  canvas.width = canvas.height = 4;
  const png = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve));
  setThumbnailReader(async () => new Uint8Array(await png!.arrayBuffer()));
  let decoded = () => {};
  const decodedOn: HTMLImageElement[] = [];
  vi.spyOn(HTMLImageElement.prototype, 'decode').mockImplementation(function (
    this: HTMLImageElement,
  ) {
    decodedOn.push(this);
    return new Promise<void>((resolve) => (decoded = resolve));
  });
  const target = document.body.appendChild(document.createElement('div'));
  target.style.cssText = 'width: 40px; height: 60px';
  shown = mount(Thumb, { target, props: { name: 'decode-test.png' } });
  await vi.waitFor(() => expect(decodedOn).toHaveLength(1));
  // Decoded once, on the picture that shows: no second load of the same image.
  const image = target.querySelector('img')!;
  expect(decodedOn[0]).toBe(image);
  expect(getComputedStyle(image).opacity).toBe('0');
  decoded();
  await vi.waitFor(() => expect(getComputedStyle(image).opacity).toBe('1'));
  expect(decodedOn).toHaveLength(1);
});
