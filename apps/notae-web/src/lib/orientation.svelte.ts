/** The window is taller than it is wide (Android: the portrait orientation). */
export function isPortrait(width: number, height: number): boolean {
  return height > width;
}

class Orientation {
  portrait = $state(isPortrait(window.innerWidth, window.innerHeight));

  constructor() {
    window.addEventListener('resize', () => {
      this.portrait = isPortrait(window.innerWidth, window.innerHeight);
    });
  }
}

export const orientation = new Orientation();
