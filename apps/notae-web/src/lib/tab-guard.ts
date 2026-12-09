// One tab at a time: the tab holding the Web Lock "notae-db" owns the database for its whole life.
// Another tab can take the lock over; the tab that loses it is told so and must stop its Worker.

const LOCK = 'notae-db';
/** How often, and how far apart, a held lock is asked for again: a reload's old page may still hold it. */
const TRIES = 5;
const TRY_GAP_MS = 250;

export type Guard = {
  state: 'held' | 'elsewhere' | 'taken';
  takeOver(): Promise<void>;
  onTaken(cb: () => void): void;
};

export async function acquireTab(locks: LockManager = navigator.locks): Promise<Guard> {
  const takenCallbacks: (() => void)[] = [];
  /** The take over that runs, if any: a second one waits for it rather than stealing again. */
  let takingOver: Promise<void> | null = null;

  // Resolves once the request is answered: true when the lock is ours. The lock is then kept
  // until another tab steals it, which rejects the request. A request refused before it is
  // answered resolves false.
  const hold = (options: LockOptions) =>
    new Promise<boolean>((answered) => {
      let wasAnswered = false;
      locks
        .request(LOCK, options, (lock) => {
          wasAnswered = true;
          answered(lock !== null);
          return lock === null ? undefined : new Promise<never>(() => {});
        })
        .catch(() => {
          if (!wasAnswered) {
            answered(false);
            return;
          }
          guard.state = 'taken';
          for (const cb of takenCallbacks) cb();
        });
    });

  const guard: Guard = {
    state: 'elsewhere',
    takeOver() {
      takingOver ??= hold({ steal: true }).then(() => {
        guard.state = 'held';
      });
      return takingOver;
    },
    onTaken(cb) {
      takenCallbacks.push(cb);
    },
  };
  for (let i = 0; i < TRIES; i++) {
    if (i > 0) await new Promise((resolve) => setTimeout(resolve, TRY_GAP_MS));
    if (await hold({ ifAvailable: true })) {
      guard.state = 'held';
      break;
    }
  }
  return guard;
}
