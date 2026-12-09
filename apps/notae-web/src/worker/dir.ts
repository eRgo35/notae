// A folder of files: OPFS in the Worker, memory in tests. The only file that touches OPFS from
// the Worker, so library.ts runs its tests on MemoryDir. Paths are `/`-separated and relative
// to the folder; '' is the folder itself.

export interface Dir {
  /** Writes [bytes] to the file at [path], creating its folders. */
  write(path: string, bytes: Uint8Array): Promise<void>;
  /** The file at [path]; null when there is none. */
  read(path: string): Promise<Uint8Array | null>;
  /** Removes the file or folder (with everything in it) at [path]; nothing when it is missing. */
  remove(path: string): Promise<void>;
  /** The names of the files and folders directly in the folder [prefix]; none when it is missing. */
  list(prefix: string): Promise<string[]>;
  /** The bytes the browser still lets this origin store. */
  free(): Promise<number>;
}

const segments = (path: string) => path.split('/').filter((s) => s !== '');

const isNotFound = (error: unknown) =>
  error instanceof DOMException &&
  (error.name === 'NotFoundError' || error.name === 'TypeMismatchError');

/** The OPFS folder [root]; write() uses sync access handles, so only a Worker can write. */
export async function opfsDir(root: 'notae-library'): Promise<Dir> {
  const top = await (
    await navigator.storage.getDirectory()
  ).getDirectoryHandle(root, {
    create: true,
  });
  const folder = async (parts: string[], create: boolean) => {
    let at = top;
    for (const part of parts) at = await at.getDirectoryHandle(part, { create });
    return at;
  };
  return {
    async write(path, bytes) {
      const parts = segments(path);
      const name = parts.pop() ?? '';
      const file = await (await folder(parts, true)).getFileHandle(name, { create: true });
      const handle = await file.createSyncAccessHandle();
      try {
        handle.truncate(0);
        handle.write(bytes, { at: 0 });
        handle.flush();
      } finally {
        handle.close();
      }
    },
    async read(path) {
      const parts = segments(path);
      const name = parts.pop() ?? '';
      try {
        const file = await (await (await folder(parts, false)).getFileHandle(name)).getFile();
        return new Uint8Array(await file.arrayBuffer());
      } catch (error) {
        if (isNotFound(error)) return null;
        throw error;
      }
    },
    async remove(path) {
      const parts = segments(path);
      const name = parts.pop() ?? '';
      try {
        await (await folder(parts, false)).removeEntry(name, { recursive: true });
      } catch (error) {
        if (!isNotFound(error)) throw error;
      }
    },
    async list(prefix) {
      try {
        const names: string[] = [];
        for await (const name of (await folder(segments(prefix), false)).keys()) names.push(name);
        return names;
      } catch (error) {
        if (isNotFound(error)) return [];
        throw error;
      }
    },
    async free() {
      const { quota = 0, usage = 0 } = await navigator.storage.estimate();
      return quota - usage;
    },
  };
}

/** A Dir in memory, with [free] bytes to spare (unlimited by default). */
export class MemoryDir implements Dir {
  readonly #files = new Map<string, Uint8Array>();
  readonly #free: number;

  constructor(free = Number.POSITIVE_INFINITY) {
    this.#free = free;
  }

  async write(path: string, bytes: Uint8Array): Promise<void> {
    this.#files.set(segments(path).join('/'), bytes.slice());
  }

  async read(path: string): Promise<Uint8Array | null> {
    return this.#files.get(segments(path).join('/'))?.slice() ?? null;
  }

  async remove(path: string): Promise<void> {
    const target = segments(path).join('/');
    for (const key of [...this.#files.keys()]) {
      if (key === target || key.startsWith(`${target}/`)) this.#files.delete(key);
    }
  }

  async list(prefix: string): Promise<string[]> {
    const parts = segments(prefix);
    const names = new Set<string>();
    for (const key of this.#files.keys()) {
      const keyParts = segments(key);
      const child = keyParts[parts.length];
      if (child !== undefined && parts.every((p, i) => keyParts[i] === p)) names.add(child);
    }
    return [...names];
  }

  async free(): Promise<number> {
    return this.#free;
  }
}
