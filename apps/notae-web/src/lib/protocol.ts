// The messages between the main thread and the core's Worker.
import type {
  Action,
  Backfill,
  Effect,
  PdfOpenError,
  QrMatrix,
  QrPayload,
  Snapshot,
  SyncError,
  SyncKinds,
} from './core/types';

/** What the Worker is doing to replace the library (Tasks 8 and 9 post it). */
export type ImportState =
  | { kind: 'unpacking'; name: string }
  | { kind: 'downloading'; name: string; read: number; total: number }
  /** The scores are in, but the `.ntz` they came from has no library data. */
  | { kind: 'noLibraryData' }
  | { kind: 'failed'; reason: 'not_zip' | 'no_pdfs' | 'no_space' | 'unreadable'; detail?: string }
  | {
      kind: 'linkFailed';
      reason: 'offline' | 'http' | 'not_zip' | 'no_space';
      url: string;
      keepUpdated: boolean;
    };

/** The saved link's last check (Task 9). */
export type LinkStatus = {
  url: string;
  checkedAt: number;
  result: 'checking' | 'up_to_date' | 'updated' | 'waiting' | 'offline' | 'failed';
  read: number;
  total: number;
};

export type ToWorker =
  /** The core, compiled by the page from the download index.html starts (#177): sent once, before the Worker can start. */
  | { type: 'core'; module: WebAssembly.Module }
  | { type: 'dispatch'; action: Action }
  /** The page is being hidden or closed: what was written goes to the disk now, not in a moment. With an id, answered. */
  | { type: 'flush'; id?: number }
  | { type: 'back'; id: number }
  | { type: 'importZip'; file: File }
  | { type: 'importFolder'; folder: FileSystemDirectoryHandle }
  | { type: 'downloadLink'; url: string; keepUpdated: boolean }
  | { type: 'checkLink'; manual: boolean }
  | { type: 'stopLink' }
  | { type: 'readData'; id: number; name: string }
  | { type: 'storeTexts'; texts: [string, string][] }
  | { type: 'storeThumbnail'; noteKey: string; png: Uint8Array }
  | { type: 'backfillTried'; keys: string[] }
  | { type: 'pdfOpened'; error: PdfOpenError | null }
  /** The export from WriteExport was handed to the browser (null), or why not. */
  | { type: 'fileWritten'; error: string | null }
  /** The text of the file chosen after PickImportFile. */
  | { type: 'importFileRead'; text: string }
  | { type: 'importFileFailed'; detail: string }
  | { type: 'syncCreate'; server: string }
  | { type: 'syncJoin'; server: string; words: string }
  | { type: 'syncNow' }
  /** Notae is in front: a round, unless one ran in the last few minutes. */
  | { type: 'syncForeground' }
  | { type: 'syncSetKinds'; kinds: SyncKinds }
  | { type: 'syncLeave' }
  | { type: 'syncDelete' }
  | { type: 'syncWords'; id: number }
  | { type: 'syncQr'; id: number }
  /** A camera frame, 8-bit grey by row. */
  | { type: 'decodeQr'; id: number; gray: Uint8Array; width: number; height: number };

export type FromWorker =
  | { type: 'snapshot'; snapshot: Snapshot }
  | { type: 'effect'; effect: Effect }
  | { type: 'back'; id: number; handled: boolean }
  | { type: 'flushed'; id: number }
  | { type: 'data'; id: number; bytes: Uint8Array | null }
  | { type: 'library'; dir: string | null }
  | { type: 'import'; state: ImportState | null }
  | { type: 'link'; status: LinkStatus | null }
  | { type: 'backfill'; items: Backfill[] }
  | { type: 'syncWords'; id: number; words: string | null }
  | { type: 'syncQr'; id: number; matrix: QrMatrix | null }
  | { type: 'qrPayload'; id: number; payload: QrPayload | null }
  /** Why Create or Join did not begin; how a begun round went is in the snapshot. */
  | { type: 'syncFailed'; error: SyncError }
  | { type: 'storageBusy' }
  | { type: 'fatal'; message: string };
