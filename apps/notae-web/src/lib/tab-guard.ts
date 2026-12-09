// One tab at a time: the tab holding the Web Lock "notae-db" owns the database for its whole life.
// Another tab can take the lock over; the tab that loses it is told so and must stop its Worker.

const LOCK = 'notae-db';

export type Guard = {
  state: 'held' | 'elsewhere' | 'taken';
  takeOver(): Promise<void>;
  onTaken(cb: () => void): void;
};

export async function acquireTab(locks: LockManager = navigator.locks): Promise<Guard> {
  const takenCallbacks: (() => void)[] = [];

  // Resolves once the request is answered: true when the lock is ours. The lock is then kept
  // until another tab steals it, which rejects the request.
  const hold = (options: LockOptions) =>
    new Promise<boolean>((answered) => {
      locks
        .request(LOCK, options, (lock) => {
          answered(lock !== null);
          return lock === null ? undefined : new Promise<never>(() => {});
        })
        .catch(() => {
          guard.state = 'taken';
          for (const cb of takenCallbacks) cb();
        });
    });

  const guard: Guard = {
    state: 'elsewhere',
    async takeOver() {
      await hold({ steal: true });
      guard.state = 'held';
    },
    onTaken(cb) {
      takenCallbacks.push(cb);
    },
  };
  if (await hold({ ifAvailable: true })) guard.state = 'held';
  return guard;
}
