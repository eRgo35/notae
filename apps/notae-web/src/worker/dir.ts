// A folder of files: OPFS in the Worker, memory in tests. The only file that touches OPFS from
// the Worker, so library.ts runs its tests on MemoryDir. Paths are `/`-separated and relative
// to the folder; '' is the folder itself.

export interface Dir {
  /** Writes [bytes] to the file at [path], creating its folders. */
  write(path: string, bytes: Uint8Array): Promise<void>;
  /** Starts the file at [path] afresh (creating its folders), to be written in parts: a download. */
  create(path: string): Promise<FileSink>;
  /** The file at [path]; null when there is none. */
  read(path: string): Promise<Uint8Array | null>;
  /** The file at [path] as a Blob read from storage as it is used; null when there is none. */
  file(path: string): Promise<Blob | null>;
  /** Removes the file or folder (with everything in it) at [path]; nothing when it is missing. */
  remove(path: string): Promise<void>;
  /** The names of the files and folders directly in the folder [prefix]; none when it is missing. */
  list(prefix: string): Promise<string[]>;
  /** The bytes the browser still lets this origin store. */
  free(): Promise<number>;
}

/** A file being written in parts; close() must be called, also after a failure. */
export interface FileSink {
  append(bytes: Uint8Array): Promise<void>;
  close(): Promise<void>;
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
  const fileAt = async (path: string) => {
    const parts = segments(path);
    const name = parts.pop() ?? '';
    try {
      return await (await (await folder(parts, false)).getFileHandle(name)).getFile();
    } catch (error) {
      if (isNotFound(error)) return null;
      throw error;
    }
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
    async create(path) {
      const parts = segments(path);
      const name = parts.pop() ?? '';
      const file = await (await folder(parts, true)).getFileHandle(name, { create: true });
      const handle = await file.createSyncAccessHandle();
      let at = 0;
      try {
        handle.truncate(0);
      } catch (error) {
        handle.close();
        throw error;
      }
      return {
        async append(bytes) {
          at += handle.write(bytes, { at });
        },
        async close() {
          try {
            handle.flush();
          } finally {
            handle.close();
          }
        },
      };
    },
    async read(path) {
      const file = await fileAt(path);
      return file === null ? null : new Uint8Array(await file.arrayBuffer());
    },
    file: fileAt,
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

  async create(path: string): Promise<FileSink> {
    const parts: Uint8Array[] = [];
    await this.write(path, new Uint8Array());
    return {
      append: async (bytes) => {
        parts.push(bytes.slice());
      },
      close: async () => {
        await this.write(path, new Uint8Array(await new Blob(parts as BlobPart[]).arrayBuffer()));
      },
    };
  }

  async read(path: string): Promise<Uint8Array | null> {
    return this.#files.get(segments(path).join('/'))?.slice() ?? null;
  }

  async file(path: string): Promise<Blob | null> {
    const bytes = this.#files.get(segments(path).join('/'));
    return bytes === undefined ? null : new Blob([bytes.slice() as BlobPart]);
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
