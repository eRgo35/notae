/** A tile's place in its grid, in the grid's own pixels. */
export interface Slot {
  left: number;
  top: number;
  width: number;
  height: number;
}

/** The slot whose middle is nearest to the middle of a tile of [size] whose corner is at [corner]. */
export function nearestSlot(
  slots: Slot[],
  corner: { left: number; top: number },
  size: { width: number; height: number },
): number {
  const x = corner.left + size.width / 2;
  const y = corner.top + size.height / 2;
  let [best, least] = [0, Infinity];
  slots.forEach((slot, i) => {
    const away = Math.hypot(slot.left + slot.width / 2 - x, slot.top + slot.height / 2 - y);
    if (away < least) [best, least] = [i, away];
  });
  return best;
}

/** Where tile [i] shows while the one at [from] is held over the slot [to]: those between them make room. */
export function shownAt(i: number, from: number, to: number): number {
  if (i === from) return to;
  if (from < i && i <= to) return i - 1;
  if (to <= i && i < from) return i + 1;
  return i;
}
