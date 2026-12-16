// The browser's side of the core's WriteExport, ShareSet and ShareScores effects (EffectHandler.kt): a file is
// handed to the share sheet where the browser can share files, else downloaded.
import type { Effect } from './core/types';

/** Saves [file] through the browser's downloads. */
export function download(file: File, doc: Document = document): void {
  const url = URL.createObjectURL(file);
  const link = doc.createElement('a');
  link.href = url;
  link.download = file.name;
  link.hidden = true;
  doc.body.append(link);
  link.click();
  link.remove();
  // Long enough for the browser to start reading it.
  setTimeout(() => URL.revokeObjectURL(url), 60_000);
}

type Sharer = Pick<Navigator, 'share' | 'canShare'>;

/**
 * Shares the set file with its plain-text list, or downloads the file when the browser cannot share files (or refuses
 * now: the share sheet needs a recent tap, which the round trip to the core may have used up). The user closing the
 * sheet is not a failure. Returns how it went out.
 */
export async function shareSet(
  effect: Effect & { type: 'ShareSet' },
  nav: Partial<Sharer> = navigator,
  save: (file: File) => void = download,
): Promise<'shared' | 'cancelled' | 'downloaded'> {
  const file = new File([effect.json], effect.file_name, { type: 'application/json' });
  const data = { files: [file], text: effect.text };
  if (typeof nav.share === 'function' && nav.canShare?.(data) === true) {
    try {
      await nav.share(data);
      return 'shared';
    } catch (error) {
      if (error instanceof DOMException && error.name === 'AbortError') return 'cancelled';
      console.warn('notae: cannot share the set; downloading it:', error);
    }
  }
  save(file);
  return 'downloaded';
}

/**
 * Shares the picked scores (the selection's Share) as PDF files, read through [read] from the library by their paths,
 * or downloads them one by one where the browser cannot share files or refuses now. Returns how they went out.
 */
export async function shareScores(
  effect: Effect & { type: 'ShareScores' },
  read: (relativePath: string) => Promise<File>,
  nav: Partial<Sharer> = navigator,
  save: (file: File) => void = download,
): Promise<'shared' | 'cancelled' | 'downloaded'> {
  const files = await Promise.all(
    effect.relative_paths.map(async (path) => {
      const name = path.split('/').pop() ?? path;
      return new File([await read(path)], name, { type: 'application/pdf' });
    }),
  );
  const data = { files };
  if (typeof nav.share === 'function' && nav.canShare?.(data) === true) {
    try {
      await nav.share(data);
      return 'shared';
    } catch (error) {
      if (error instanceof DOMException && error.name === 'AbortError') return 'cancelled';
      console.warn('notae: cannot share the scores; downloading them:', error);
    }
  }
  for (const file of files) save(file);
  return 'downloaded';
}

/** The export file, as a file to download. */
export function exportFile(effect: Effect & { type: 'WriteExport' }): File {
  return new File([effect.json], effect.suggested_name, { type: 'application/json' });
}
