// Storage safety (the spec's "Storage safety"): how much the browser keeps for Notae, whether it
// keeps it for good, asking it to, and whether this is a Safari tab on an iPhone or iPad, whose
// data does not carry over into the installed app.
import { language } from './i18n';

export type StorageState = { usage: number; quota: number; persisted: boolean };

/** What the browser says Notae uses and may use, and whether it keeps it; null when it cannot say. */
export async function storageState(storage = navigator.storage): Promise<StorageState | null> {
  if (typeof storage?.estimate !== 'function') return null;
  try {
    const { usage = 0, quota = 0 } = await storage.estimate();
    const persisted = typeof storage.persisted === 'function' ? await storage.persisted() : false;
    return { usage, quota, persisted };
  } catch (error) {
    console.warn('notae: cannot read the storage estimate:', error);
    return null;
  }
}

/** Asks the browser to keep Notae's data when space runs low; true when it will. */
export async function keepData(storage = navigator.storage): Promise<boolean> {
  if (typeof storage?.persist !== 'function') return false;
  try {
    return await storage.persist();
  } catch (error) {
    console.warn('notae: cannot ask to keep the data:', error);
    return false;
  }
}

type Platform = {
  userAgent: string;
  maxTouchPoints: number;
  standalone?: boolean;
  displayModeStandalone: boolean;
};

function platform(): Platform {
  const nav = navigator as Navigator & { standalone?: boolean };
  return {
    userAgent: nav.userAgent,
    maxTouchPoints: nav.maxTouchPoints,
    standalone: nav.standalone,
    displayModeStandalone: matchMedia('(display-mode: standalone)').matches,
  };
}

/**
 * True in Safari on an iPhone or iPad outside the installed app. An iPad asks for the desktop site and says it is a Mac,
 * but a Mac has no touch screen.
 */
export function needsInstall(p: Platform = platform()): boolean {
  const ios =
    /iPhone|iPad|iPod/.test(p.userAgent) || (/Macintosh/.test(p.userAgent) && p.maxTouchPoints > 1);
  return ios && p.standalone !== true && !p.displayModeStandalone;
}

/** [bytes] in the largest unit that keeps a number of at least 1, as "84 MB". */
export function formatBytes(bytes: number): string {
  const units = ['byte', 'kilobyte', 'megabyte', 'gigabyte', 'terabyte'] as const;
  let value = bytes;
  let unit = 0;
  while (value >= 1000 && unit < units.length - 1) {
    value /= 1000;
    unit++;
  }
  return new Intl.NumberFormat(language(), {
    style: 'unit',
    unit: units[unit],
    unitDisplay: 'short',
    maximumFractionDigits: value < 10 && unit > 0 ? 1 : 0,
  }).format(value);
}
