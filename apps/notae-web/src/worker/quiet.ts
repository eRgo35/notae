// What keeps the Worker's answers quick (#166): its file flushes batched, and a snapshot the page already has not sent
// again.

/** The methods of FileSystemSyncAccessHandle this changes. */
type Flushable = {
  flush(): void;
  close(): void;
  write(buffer: AllowSharedBufferSource, options?: { at?: number }): number;
  truncate(size: number): void;
};

/** How long written data may wait for its flush: one batch per this many milliseconds at most. */
export const FLUSH_DELAY_MS = 250;

/**
 * Makes flush() on the handles of [proto] (FileSystemSyncAccessHandle.prototype) wait for a batch that [schedule] runs
 * a little later, so one action's several SQLite syncs cost one flush per file, after its snapshot is out. The data is
 * written at once and is read back as written; only its flush to the disk waits. A handle that closes is flushed
 * first, and flushNow() flushes everything waiting, for a page about to be hidden or closed.
 *
 * A flush is also SQLite's write barrier: a rollback journal is synced before the database is written, and the
 * database before the journal goes. So a write or truncate to one file first flushes every other file still waiting,
 * and the disk never holds a later write without the flushes it came after. Repeated syncs of one file still coalesce.
 */
export function deferFlushes(
  proto: Flushable,
  schedule: (run: () => void) => void = (run) => setTimeout(run, FLUSH_DELAY_MS),
): { flushNow(): void } {
  const realFlush = proto.flush;
  const realClose = proto.close;
  const realWrite = proto.write;
  const realTruncate = proto.truncate;
  const waiting = new Set<Flushable>();
  let scheduled = false;
  // Too late to tell SQLite: a flush that fails is only told about.
  const flushQuietly = (handle: Flushable) => {
    try {
      realFlush.call(handle);
    } catch (error) {
      console.warn('notae: cannot flush a file:', error);
    }
  };
  const flushNow = () => {
    scheduled = false;
    for (const handle of [...waiting]) {
      waiting.delete(handle);
      flushQuietly(handle);
    }
  };
  proto.flush = function (this: Flushable) {
    waiting.add(this);
    if (scheduled) return;
    scheduled = true;
    schedule(flushNow);
  };
  /** The barrier before [handle] changes: every other file's waiting flush first. */
  const flushOthers = (handle: Flushable) => {
    for (const other of [...waiting]) {
      if (other === handle) continue;
      waiting.delete(other);
      flushQuietly(other);
    }
  };
  proto.write = function (this: Flushable, buffer, options) {
    flushOthers(this);
    return realWrite.call(this, buffer, options);
  };
  proto.truncate = function (this: Flushable, size) {
    flushOthers(this);
    realTruncate.call(this, size);
  };
  proto.close = function (this: Flushable) {
    if (waiting.delete(this)) flushQuietly(this);
    realClose.call(this);
  };
  return { flushNow };
}

/** Lets through only a snapshot whose revision differs from the last one let through: equal revisions, equal snapshots. */
export class SnapshotFilter {
  #last: number | null = null;

  fresh(snapshot: { revision: number }): boolean {
    if (snapshot.revision === this.#last) return false;
    this.#last = snapshot.revision;
    return true;
  }
}
