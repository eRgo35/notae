// The sync secret, the server's address and the 32-byte seed behind the 24 words, in an IndexedDB database
// of its own: not in the core's data files, which the page can read through the Worker. Any script of
// this origin can still read it (accepted in ADR 0008). What is asked for happens in order.

export type SyncSecret = { server: string; seedHex: string };

const DATABASE = 'notae-sync';
const STORE = 'secret';
const KEY = 'chain';

let last: Promise<unknown> = Promise.resolve();

export function loadSecret(): Promise<SyncSecret | null> {
  return inOrder('readonly', (store) => store.get(KEY)).then(
    (found) => (found as SyncSecret | undefined) ?? null,
  );
}

export async function saveSecret(secret: SyncSecret): Promise<void> {
  await inOrder('readwrite', (store) => store.put(secret, KEY));
}

export async function forgetSecret(): Promise<void> {
  await inOrder('readwrite', (store) => store.delete(KEY));
}

/** Runs [request] once everything asked for before is done, and waits until it is on disk. */
function inOrder(
  mode: IDBTransactionMode,
  request: (store: IDBObjectStore) => IDBRequest,
): Promise<unknown> {
  const run = last.then(async () => {
    const database = await openDatabase();
    try {
      return await new Promise((resolve, reject) => {
        const transaction = database.transaction(STORE, mode);
        const asked = request(transaction.objectStore(STORE));
        transaction.oncomplete = () => resolve(asked.result);
        transaction.onabort = () => reject(transaction.error);
      });
    } finally {
      database.close();
    }
  });
  last = run.catch(() => undefined);
  return run;
}

function openDatabase(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    const opening = indexedDB.open(DATABASE, 1);
    opening.onupgradeneeded = () => opening.result.createObjectStore(STORE);
    opening.onsuccess = () => resolve(opening.result);
    opening.onerror = () => reject(opening.error);
  });
}
