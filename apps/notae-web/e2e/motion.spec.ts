// The screen changes of the W4 motion spec (#166): shared axis, 90 ms out and 220 ms in with a 24 px slide, and a
// 120 ms fade only when the system asks for reduced motion. Chromium only: the animations are read off the view
// transition, which the test watches start.
import { expect, keepTour, test, type Page } from './fixtures';
import { writeFileSync } from 'node:fs';
import { makeZip } from '../src/worker/zip-test-helpers';
import { SAMPLES_PATH, withLibraryData } from './samples';

type Seen = {
  pseudo: string;
  duration: number;
  delay: number;
  properties: string[];
  transforms: string[];
};

/** Records, for each view transition, the animations of its pseudo-elements once they run. */
async function watchTransitions(page: Page): Promise<void> {
  await page.addInitScript(() => {
    const w = window as unknown as { transitions: Seen[][] };
    w.transitions = [];
    const start = Document.prototype.startViewTransition;
    if (typeof start !== 'function') return;
    document.startViewTransition = function (this: Document, ...args) {
      const transition = start.apply(this, args);
      transition.ready.then(
        () =>
          w.transitions.push(
            document.getAnimations().flatMap((animation) => {
              const effect = animation.effect;
              if (!(effect instanceof KeyframeEffect)) return [];
              const pseudo = effect.pseudoElement ?? '';
              if (!pseudo.startsWith('::view-transition')) return [];
              const frames = effect.getKeyframes();
              const timing = effect.getComputedTiming();
              return [
                {
                  pseudo,
                  duration: Number(timing.duration),
                  delay: Number(timing.delay),
                  properties: [
                    ...new Set(
                      frames.flatMap((frame) =>
                        Object.keys(frame).filter(
                          (key) =>
                            !['offset', 'computedOffset', 'easing', 'composite'].includes(key),
                        ),
                      ),
                    ),
                  ],
                  transforms: frames.flatMap((frame) =>
                    typeof frame.transform === 'string' ? [frame.transform] : [],
                  ),
                },
              ];
            }),
          ),
        () => {},
      );
      return transition;
    };
  });
}

async function imported(page: Page): Promise<void> {
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(SAMPLES_PATH);
  // The scan's end, not its first "0 scores": on a busy machine it takes more than expect's 5 s (#167).
  await expect(page.getByRole('status').filter({ hasText: /^Finished:/ })).toBeVisible({
    timeout: 30_000,
  });
  await expect(page.locator('.groups li')).toHaveCount(12);
}

/** Imports three scores of three composers, so the filter row has its composer chip, and waits for the scan's end. */
async function withComposers(page: Page, path: string): Promise<void> {
  const scores = ['Bach', 'Mozart', 'Vivaldi'].map((composer, i) => ({
    name: `${composer}.pdf`,
    data: new TextEncoder().encode(`%PDF-1.4 ${composer}`),
    entry: { number: i + 1, title: `By ${composer}`, composer },
  }));
  writeFileSync(path, await makeZip(await withLibraryData(scores)));
  await page.goto('/');
  await page.locator('input[type=file][accept*=".zip"]').setInputFiles(path);
  await expect(page.getByRole('status').filter({ hasText: /^Finished:/ })).toBeVisible({
    timeout: 30_000,
  });
  await expect(page.locator('.groups li')).toHaveCount(3);
}

/** The animations of the next view transition, once it has run. */
async function nextTransition(page: Page, count: number): Promise<Seen[]> {
  await expect
    .poll(() =>
      page.evaluate(() => (window as unknown as { transitions: Seen[][] }).transitions.length),
    )
    .toBe(count);
  const all = await page.evaluate(
    () => (window as unknown as { transitions: Seen[][] }).transitions,
  );
  return all[count - 1] ?? [];
}

const of = (seen: Seen[], pseudo: string) => seen.find((s) => s.pseudo === pseudo);

test.describe('screen changes (W4)', () => {
  test.skip(
    ({ browserName }) => browserName !== 'chromium',
    'the transitions are read in Chromium',
  );

  test('library_to_settings_uses_shared_axis', async ({ page }) => {
    await watchTransitions(page);
    await imported(page);

    await page.getByRole('button', { name: 'Settings', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Settings' })).toBeVisible();
    const forward = await nextTransition(page, 1);
    const out = of(forward, '::view-transition-old(root)');
    const into = of(forward, '::view-transition-new(root)');
    expect(out).toMatchObject({ duration: 90, delay: 0 });
    expect(into).toMatchObject({ duration: 220, delay: 90 });
    // Only transform and opacity move; the old screen goes left, the new one comes from the right.
    for (const seen of forward)
      expect(['opacity', 'transform']).toEqual(expect.arrayContaining(seen.properties));
    expect(out?.transforms.join(' ')).toContain('-24px');
    expect(into?.transforms.join(' ')).toMatch(/\(24px/);

    await page.getByRole('button', { name: 'Back to library' }).click();
    await expect(page.locator('.groups li')).toHaveCount(12);
    const back = await nextTransition(page, 2);
    // Back travels the other way.
    expect(of(back, '::view-transition-old(root)')?.transforms.join(' ')).toMatch(/\(24px/);
    expect(of(back, '::view-transition-new(root)')?.transforms.join(' ')).toContain('-24px');
  });

  test('reduced_motion_fades_only', async ({ page }) => {
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await watchTransitions(page);
    await imported(page);

    await page.getByRole('button', { name: 'Settings', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Settings' })).toBeVisible();
    const seen = await nextTransition(page, 1);
    expect(of(seen, '::view-transition-old(root)')).toMatchObject({ duration: 120, delay: 0 });
    expect(of(seen, '::view-transition-new(root)')).toMatchObject({ duration: 120, delay: 0 });
    for (const s of seen) expect(s.properties).toEqual(['opacity']);
  });
});

test.describe('large title (W4)', () => {
  test.skip(
    ({ browserName }) => browserName !== 'chromium',
    'scroll-driven animations are read in Chromium',
  );

  /** The large title's scale, as drawn, once the page is scrolled to [y]. */
  async function titleScaleAt(page: Page, y: number): Promise<number> {
    await page.evaluate((top) => window.scrollTo(0, top), y);
    await page.evaluate(() => new Promise((done) => requestAnimationFrame(() => done(null))));
    return page.evaluate(() => {
      const shown = getComputedStyle(document.querySelector('.heading h1')!).transform;
      return shown === 'none' ? 1 : new DOMMatrix(shown).a;
    });
  }

  test('large_title_scales_with_the_scroll', async ({ page }) => {
    await page.setViewportSize({ width: 1280, height: 400 });
    await imported(page);
    expect(await titleScaleAt(page, 0)).toBe(1);
    const half = await titleScaleAt(page, 24);
    expect(half).toBeLessThan(1);
    expect(await titleScaleAt(page, 48)).toBeLessThan(half);
  });

  test('the large title is back in a short section after a long one scrolled down (#214)', async ({
    page,
  }) => {
    await page.setViewportSize({ width: 1280, height: 400 });
    await imported(page);
    await page.evaluate(() => window.scrollTo(0, 200));
    await page
      .getByRole('navigation')
      .getByRole('button', { name: /^Recent/ })
      .click();
    await expect(page.locator('.heading h1')).toHaveText('Recent');
    await expect
      .poll(() => page.evaluate(() => document.documentElement.dataset.screenChange ?? null))
      .toBeNull();
    await expect(page.locator('.heading h1')).toHaveCSS('opacity', '1');
  });

  test('reduced_motion_title_does_not_scale', async ({ page }) => {
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await page.setViewportSize({ width: 1280, height: 400 });
    await imported(page);
    expect(await titleScaleAt(page, 24)).toBe(1);
    expect(await titleScaleAt(page, 48)).toBe(1);
  });
});

test('a pressed button darkens at once and keeps its own shadow (#166)', async ({ page }) => {
  await imported(page);
  // A button with a shadow of its own, as a raised one would have.
  await page.addStyleTag({ content: '.search-field { box-shadow: 0 1px 2px rgb(255, 0, 0); }' });
  const field = page.locator('.search-field');
  const box = (await field.boundingBox())!;
  await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2);
  await page.mouse.down();
  const pressed = await field.evaluate((element) => {
    const style = getComputedStyle(element);
    return { shadow: style.boxShadow, image: style.backgroundImage };
  });
  await page.mouse.up();
  expect(pressed.shadow).toBe('rgb(255, 0, 0) 0px 1px 2px 0px');
  expect(pressed.image).toContain('gradient');
});

// The screens of W1 (#214), like the Android app: a score slides in from the right over the library (Long, 300 ms)
// and Back slides it away; All scores, Recent, Favorites and Sets cross-fade (150 ms) with the side menu still; a set
// comes in and goes like a score, beside the side menu; the details pane slides in from the right and a new score in
// it fades the old one out, then itself in; menus grow from their button and dialogs fade and scale in. With less
// motion, nothing moves: it all fades. Each is stepped frame by frame, the animations paused.

/** Pauses each view transition as it starts, for frames(): its animations are stepped by hand. */
async function holdTransitions(page: Page): Promise<void> {
  await page.addInitScript(() => {
    const w = window as unknown as { held: number };
    w.held = 0;
    const start = Document.prototype.startViewTransition;
    if (typeof start !== 'function') return;
    document.startViewTransition = function (this: Document, ...args) {
      const transition = start.apply(this, args);
      transition.ready.then(
        () => {
          for (const animation of document.getAnimations())
            if (
              (animation.effect as KeyframeEffect | null)?.pseudoElement?.startsWith(
                '::view-transition',
              )
            )
              animation.pause();
          w.held += 1;
        },
        () => {},
      );
      return transition;
    };
  });
}

/** Waits for the [count]th view transition to be held. */
async function held(page: Page, count: number): Promise<void> {
  await expect
    .poll(() => page.evaluate(() => (window as unknown as { held: number }).held))
    .toBe(count);
}

type Drawn = { opacity: number; x: number; y: number; scale: number; z: string; clip: string };

/** How [pseudos] are drawn [ms] into the held view transition. */
async function transitionAt(
  page: Page,
  ms: number,
  pseudos: string[],
): Promise<Record<string, Drawn>> {
  return page.evaluate(
    ([at, names]) => {
      for (const animation of document.getAnimations())
        if (
          (animation.effect as KeyframeEffect | null)?.pseudoElement?.startsWith(
            '::view-transition',
          )
        )
          animation.currentTime = at;
      return Object.fromEntries(
        names.map((name) => {
          const style = getComputedStyle(document.documentElement, name);
          const m = new DOMMatrix(style.transform === 'none' ? undefined : style.transform);
          return [
            name,
            {
              opacity: Number(style.opacity),
              x: m.e,
              y: m.f,
              scale: m.a,
              z: style.zIndex,
              clip: style.clipPath,
            },
          ];
        }),
      );
    },
    [ms, pseudos] as const,
  );
}

/** The longest animation of the held view transition, in ms. */
async function transitionLength(page: Page): Promise<number> {
  return page.evaluate(() =>
    Math.max(
      0,
      ...document
        .getAnimations()
        .filter((animation) =>
          (animation.effect as KeyframeEffect | null)?.pseudoElement?.startsWith(
            '::view-transition',
          ),
        )
        .map((animation) => Number(animation.effect?.getComputedTiming().endTime ?? 0)),
    ),
  );
}

/** Lets the held view transition end. */
async function release(page: Page): Promise<void> {
  await page.evaluate(() => {
    for (const animation of document.getAnimations())
      if (
        (animation.effect as KeyframeEffect | null)?.pseudoElement?.startsWith('::view-transition')
      )
        animation.finish();
  });
}

const OLD = '::view-transition-old(root)';
const NEW = '::view-transition-new(root)';
/** The frames each motion is stepped through: every 50 ms of a Long one. */
const LONG_FRAMES = [0, 50, 100, 150, 200, 250, 300];

/** A screenshot of [box] now, to compare with another frame's: the side menu must not change at all. */
async function shot(page: Page, box: { x: number; y: number; width: number; height: number }) {
  return page.screenshot({ clip: box, animations: 'allow' });
}

/** Saves the window as frame [name] of the test's filmstrip, to look at. */
async function filmFrame(page: Page, name: string): Promise<void> {
  await page.screenshot({ path: test.info().outputPath(`${name}.png`), animations: 'allow' });
}

const sectionButton = (page: Page, name: string) =>
  page.getByRole('navigation').getByRole('button', { name: new RegExp(`^${name}`) });

/** The card of the set [name] in Sets. */
const setCard = (page: Page, name: string) =>
  page.getByRole('button', { name: new RegExp(`^${name} No date`) });

/** A set named [name], made from Sets; it opens, and Back goes to Sets again. Two view transitions. */
async function madeSet(page: Page, name: string): Promise<void> {
  await sectionButton(page, 'Sets').click();
  await expect(page.getByText('No sets yet')).toBeVisible();
  await page.getByRole('button', { name: 'New set' }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('Name').fill(name);
  await dialog.getByRole('button', { name: 'Save set' }).click();
  await expect(page.getByRole('heading', { name })).toBeVisible();
  await page.getByRole('button', { name: 'Back to sets' }).click();
  await expect(setCard(page, name)).toBeVisible();
}

/** Steps a CSS animation of [selector]'s element: how its box and opacity are at each of [frames] ms. */
async function animationFrames(page: Page, selector: string, frames: number[]) {
  const element = page.locator(selector).first();
  await expect(element).toBeVisible();
  return element.evaluate((el, at) => {
    const animations = el.getAnimations();
    for (const animation of animations) animation.pause();
    const seen = at.map((ms) => {
      for (const animation of animations) animation.currentTime = ms;
      const box = el.getBoundingClientRect();
      return {
        ms,
        x: box.x,
        y: box.y,
        right: box.right,
        width: box.width,
        height: box.height,
        opacity: Number(getComputedStyle(el).opacity),
        overflow: document.documentElement.scrollWidth - document.documentElement.clientWidth,
      };
    });
    const timing = animations.map((animation) => animation.effect?.getComputedTiming());
    for (const animation of animations) animation.finish();
    return {
      seen,
      durations: timing.map((t) => Number(t?.duration ?? 0)),
      easings: animations.map((a) => (a.effect as KeyframeEffect).getKeyframes()[0]?.easing ?? ''),
    };
  }, frames);
}

const EMPHASIZED = 'cubic-bezier(0.22, 0.25, 0, 1)';

/**
 * Runs [trigger] and holds still the way out (an animation played in reverse) [selector]'s element starts with, so
 * animationFrames() can step it: a closing pane or dialog is gone once its way out ends.
 */
async function caughtLeaving(page: Page, selector: string, trigger: () => Promise<void>) {
  // A dialog's copy is new and leaves by CSS; a pane is animated by script, held as it is asked to.
  if (selector === 'dialog.leaving') return caughtOpening(page, selector, trigger);
  await page.evaluate((sel) => {
    const w = window as unknown as { caught: Promise<void> };
    w.caught = new Promise((resolve) => {
      const animate = Element.prototype.animate;
      let held = false;
      Element.prototype.animate = function (this: Element, frames, options) {
        const animation = animate.call(this, frames, options);
        if (this.matches(sel) && typeof options === 'object' && options.direction === 'reverse') {
          held = true;
          animation.pause();
          resolve();
        } else if (held && this.matches(sel)) {
          // Svelte's own empty animation comes next, and takes the pane away once it and the wait after it end.
          Element.prototype.animate = animate;
          animation.pause();
        }
        return animation;
      };
    });
  }, selector);
  await trigger();
  await page.evaluate(() => (window as unknown as { caught: Promise<void> }).caught);
}

/** Runs [trigger] and holds still the way in [selector]'s element starts with, so animationFrames() can step it. */
async function caughtOpening(page: Page, selector: string, trigger: () => Promise<void>) {
  // Paused from its first frame: on a busy machine a way in of 150 ms can be over before a script looks.
  const hold = await page.addStyleTag({
    content: `${selector} { animation-play-state: paused !important; }`,
  });
  await trigger();
  await page.waitForFunction(
    (sel) => (document.querySelector(sel)?.getAnimations() ?? []).length > 0,
    selector,
  );
  // Paused by script it stays held once the style is gone.
  await page.evaluate((sel) => {
    for (const animation of document.querySelector(sel)!.getAnimations()) animation.pause();
  }, selector);
  await hold.evaluate((style) => (style as Element).remove());
}

for (const width of [1280, 390]) {
  test.describe(`screens like the Android app at ${width} px (W1, #214)`, () => {
    test.use({ viewport: { width, height: 800 } });

    test('the score slides in from the right over the library, and Back slides it away', async ({
      page,
    }) => {
      await holdTransitions(page);
      await imported(page);
      await page.locator('.groups li').first().click();
      await page.getByRole('button', { name: 'Open score' }).click();
      await held(page, 1);
      expect(await transitionLength(page)).toBe(300);
      const opening = [];
      for (const ms of LONG_FRAMES) {
        opening.push(await transitionAt(page, ms, [OLD, NEW]));
        await filmFrame(page, `score-in-${ms}`);
      }
      await release(page);
      // The library stays where it is, whole; the score comes over it from the right edge, quick out of the gate.
      for (const frame of opening) expect(frame[OLD]).toMatchObject({ opacity: 1, x: 0, y: 0 });
      for (const frame of opening) expect(frame[NEW]).toMatchObject({ opacity: 1, y: 0 });
      const xs = opening.map((frame) => frame[NEW]!.x);
      expect(xs[0]).toBeCloseTo(width, 0);
      for (let i = 1; i < xs.length; i++) expect(xs[i]!).toBeLessThan(xs[i - 1]!);
      expect(xs.at(-1)).toBeCloseTo(0, 0);
      expect(xs[3]!).toBeLessThan(width * 0.25);
      await expect(page.getByRole('button', { name: 'Back' })).toBeVisible();

      await page.getByRole('button', { name: 'Back' }).click();
      await held(page, 2);
      expect(await transitionLength(page)).toBe(300);
      const closing = [];
      for (const ms of LONG_FRAMES) {
        closing.push(await transitionAt(page, ms, [OLD, NEW]));
        await filmFrame(page, `score-out-${ms}`);
      }
      await release(page);
      // The score goes the way it came, over the library, which is in place already.
      for (const frame of closing) expect(frame[NEW]).toMatchObject({ opacity: 1, x: 0 });
      for (const frame of closing) expect(frame[OLD]).toMatchObject({ opacity: 1, z: '1' });
      const away = closing.map((frame) => frame[OLD]!.x);
      expect(away[0]).toBeCloseTo(0, 0);
      for (let i = 1; i < away.length; i++) expect(away[i]!).toBeGreaterThan(away[i - 1]!);
      expect(away.at(-1)).toBeCloseTo(width, 0);
      await expect(page.locator('.groups li')).toHaveCount(12);
    });

    test('a set comes in from the right like a score, beside a still side menu, and goes back', async ({
      page,
    }) => {
      await holdTransitions(page);
      await imported(page);
      // Sets (a cross-fade), the new set (in) and Back to sets (out): each let through.
      const made = madeSet(page, 'Advent');
      for (let count = 1; count <= 3; count++) {
        await held(page, count);
        await release(page);
      }
      await made;

      await setCard(page, 'Advent').click();
      await held(page, 4);
      expect(await transitionLength(page)).toBe(300);
      const side =
        (await page.locator('nav.sidebar').count()) > 0
          ? await page.locator('nav.sidebar').boundingBox()
          : null;
      // Where the content starts: right of the side menu, or the window's edge on a phone.
      const still = side === null ? 0 : side.x + side.width;
      const before = side === null ? null : await shot(page, side);
      const opening = [];
      for (const ms of LONG_FRAMES) {
        opening.push(await transitionAt(page, ms, [OLD, NEW]));
        await filmFrame(page, `set-in-${ms}`);
        if (side !== null) expect(await shot(page, side)).toEqual(before);
      }
      await release(page);
      for (const frame of opening) expect(frame[OLD]).toMatchObject({ opacity: 1, x: 0 });
      const xs = opening.map((frame) => frame[NEW]!.x);
      // The set's content comes in at the window's edge and stops beside the side menu, cut off where it starts.
      expect(xs[0]! + still).toBeCloseTo(width, 0);
      for (let i = 1; i < xs.length; i++) expect(xs[i]!).toBeLessThan(xs[i - 1]!);
      expect(xs.at(-1)).toBeCloseTo(0, 0);
      if (still > 0) expect(opening[0]![NEW]!.clip).toContain(`${Math.round(still)}px`);
      await expect(page.getByRole('heading', { name: 'Advent' })).toBeVisible();

      await page.getByRole('button', { name: 'Back to sets' }).click();
      await held(page, 5);
      // The side menu shows Sets chosen again from the first frame, and then does not change.
      const back = side === null ? null : await shot(page, side);
      const closing = [];
      for (const ms of LONG_FRAMES) {
        closing.push(await transitionAt(page, ms, [OLD, NEW]));
        await filmFrame(page, `set-out-${ms}`);
        if (side !== null) expect(await shot(page, side)).toEqual(back);
      }
      await release(page);
      for (const frame of closing) expect(frame[NEW]).toMatchObject({ opacity: 1, x: 0 });
      const away = closing.map((frame) => frame[OLD]!.x);
      for (let i = 1; i < away.length; i++) expect(away[i]!).toBeGreaterThan(away[i - 1]!);
      expect(away.at(-1)! + still).toBeCloseTo(width, 0);
    });

    test('the sections cross-fade in 150 ms and nothing moves', async ({ page, browserName }) => {
      await holdTransitions(page);
      await imported(page);
      // The side menu is compared pixel by pixel: WebKit draws a paused view transition's frames differently each
      // time, so there the check could not pass reliably. Chromium and Firefox keep it.
      const side =
        browserName !== 'webkit' && (await page.locator('nav.sidebar').count()) > 0
          ? await page.locator('nav.sidebar').boundingBox()
          : null;
      await sectionButton(page, 'Recent').click();
      await held(page, 1);
      expect(await transitionLength(page)).toBe(150);
      const frames = [];
      let before: Awaited<ReturnType<typeof shot>> | null = null;
      for (const ms of [0, 50, 75, 100, 150]) {
        frames.push(await transitionAt(page, ms, [OLD, NEW]));
        await filmFrame(page, `section-${ms}`);
        if (side !== null) {
          const now = await shot(page, side);
          if (before === null) before = now;
          else expect(now).toEqual(before);
        }
      }
      await release(page);
      for (const frame of frames) {
        expect(frame[OLD]).toMatchObject({ x: 0, y: 0, scale: 1 });
        expect(frame[NEW]).toMatchObject({ x: 0, y: 0, scale: 1 });
        // A cross-fade: the two add up to the whole picture at every frame.
        expect(frame[OLD]!.opacity + frame[NEW]!.opacity).toBeCloseTo(1, 2);
      }
      expect(frames[0]![OLD]!.opacity).toBe(1);
      expect(frames[2]![NEW]!.opacity).toBeCloseTo(0.5, 2);
      expect(frames.at(-1)![NEW]!.opacity).toBe(1);
      await expect(page.getByRole('heading', { name: 'Recent', exact: true })).toBeVisible();
    });
  });
}

test.describe('the details pane (W1, #214)', () => {
  test.use({ viewport: { width: 1280, height: 800 } });

  test('it slides in from the right edge, whole, without a fade', async ({ page }) => {
    await imported(page);
    await caughtOpening(page, 'aside.pane', () => page.locator('.groups li').first().click());
    const { seen, durations, easings } = await animationFrames(
      page,
      'aside.pane',
      [0, 55, 110, 165, 220],
    );
    expect(durations).toEqual([220]);
    expect(easings).toEqual([EMPHASIZED]);
    const end = seen.at(-1)!;
    expect(seen[0]!.x).toBeCloseTo(end.x + end.width, 0);
    for (let i = 1; i < seen.length; i++) expect(seen[i]!.x).toBeLessThan(seen[i - 1]!.x);
    for (const frame of seen) {
      expect(frame.opacity).toBe(1);
      expect(frame.y).toBe(end.y);
      // The page never scrolls sideways while the pane is off its edge.
      expect(frame.overflow).toBe(0);
    }
  });

  test('it slides back out to the right edge as it closes', async ({ page }) => {
    await imported(page);
    await page.locator('.groups li').first().click();
    const pane = page.locator('aside.pane');
    await expect(pane).toBeVisible();
    await pane.evaluate((el) => el.getAnimations().forEach((a) => a.finish()));
    const rest = (await pane.boundingBox())!;
    await caughtLeaving(page, 'aside.pane', () =>
      page.getByRole('button', { name: 'Back to library' }).click(),
    );
    const { seen, easings } = await animationFrames(page, 'aside.pane', [0, 55, 110, 165, 220]);
    expect(easings).toContain(EMPHASIZED);
    expect(seen[0]!.x).toBeCloseTo(rest.x, 0);
    // Off the window's edge, by its whole width.
    expect(seen.at(-1)!.x).toBeGreaterThanOrEqual(rest.x + rest.width - 1);
    for (let i = 1; i < seen.length; i++) expect(seen[i]!.x).toBeGreaterThan(seen[i - 1]!.x);
    for (const frame of seen) {
      expect(frame.opacity).toBe(1);
      expect(frame.y).toBe(rest.y);
      expect(frame.overflow).toBe(0);
    }
    await expect(pane).toHaveCount(0);
  });

  test('details opened again while the pane leaves bring it back where it was', async ({
    page,
  }) => {
    await imported(page);
    await page.locator('.groups li').first().click();
    const pane = page.locator('aside.pane');
    await expect(pane).toBeVisible();
    await pane.evaluate((el) => el.getAnimations().forEach((a) => a.finish()));
    const rest = (await pane.boundingBox())!;
    // Held on its way out, so the next score is picked before the pane has gone, however fast the machine is.
    await caughtLeaving(page, 'aside.pane', () =>
      page.getByRole('button', { name: 'Back to library' }).click(),
    );
    await page.locator('.groups li').nth(1).click();
    await expect(pane).toHaveCount(1);
    // Held where its way out starts, the pane is in place already: its style goes once the core has the new score.
    await expect.poll(() => pane.evaluate((el) => el.getAttribute('style') ?? '')).toBe('');
    await expect.poll(async () => (await pane.boundingBox())?.x).toBe(rest.x);
    await page.getByRole('button', { name: 'Open score' }).click();
    await expect(page.locator('main.viewer')).toBeVisible();
  });

  test('Open score opens the score chosen, while the one before still fades out', async ({
    page,
  }) => {
    await imported(page);
    await page.getByRole('button', { name: /Gaudete/ }).click();
    await expect(page.getByRole('heading', { name: 'Gaudete' })).toBeVisible();
    // The body's fade is held where it starts, so the button is pressed while Gaudete is still drawn.
    await page.evaluate(() => {
      const animate = Element.prototype.animate;
      Element.prototype.animate = function (this: Element, frames, options) {
        const animation = animate.call(this, frames, options);
        if (this.matches('.details .body')) animation.pause();
        return animation;
      };
    });
    const chosen = page.getByRole('button', { name: /Veni Emmanuel/ });
    await chosen.click();
    // The core has the new score, and Gaudete is still drawn.
    await expect(chosen).toHaveAttribute('aria-current', 'true');
    await expect(page.getByRole('heading', { name: 'Gaudete' })).toBeVisible();
    await page.getByRole('button', { name: 'Open score' }).click();
    await expect(page.locator('main.viewer h1')).toHaveText('Veni Emmanuel');
  });

  test('a new score fades the old one out, then itself in, under a still bar', async ({ page }) => {
    await imported(page);
    await page.locator('.groups li').first().click();
    const details = page.getByRole('region', { name: 'Score details' });
    await expect(details.getByRole('heading', { name: 'Adeste fideles' })).toBeVisible();
    // The pane is in, its slide over.
    await page.waitForTimeout(500);
    // No frames are sampled: a busy machine draws one only every 50 to 100 ms, too seldom for a 150 ms fade. What is
    // recorded is each fade asked of the body or the bar, and how the body is drawn the moment the title changes.
    await page.evaluate(() => {
      const w = window as unknown as {
        fades: { on: string; to: number }[];
        atSwap: { body: number; bar: number } | null;
      };
      w.fades = [];
      w.atSwap = null;
      const animate = Element.prototype.animate;
      Element.prototype.animate = function (this: Element, frames, options) {
        const list = Array.isArray(frames) ? frames : [];
        const to = list.at(-1)?.opacity;
        if (to !== undefined && this.closest('.details') !== null)
          w.fades.push({ on: this.className, to: Number(to) });
        return animate.call(this, frames, options);
      };
      const details = document.querySelector('.details')!;
      new MutationObserver(() => {
        const title = details.querySelector('.body h2, .body h1')?.textContent?.trim();
        if (w.atSwap !== null || title !== 'Old Hundredth') return;
        w.atSwap = {
          body: Number(getComputedStyle(details.querySelector('.body')!).opacity),
          bar: Number(getComputedStyle(details.querySelector('.bar')!).opacity),
        };
      }).observe(details, { subtree: true, childList: true, characterData: true });
    });
    await details.getByRole('button', { name: 'Next score' }).click();
    await expect(details.getByRole('heading', { name: 'Old Hundredth' })).toBeVisible();
    const body = details.locator('.body');
    await expect.poll(() => body.evaluate((el) => getComputedStyle(el).opacity)).toBe('1');
    const { fades, atSwap } = await page.evaluate(() => {
      const w = window as unknown as {
        fades: { on: string; to: number }[];
        atSwap: { body: number; bar: number } | null;
      };
      return { fades: w.fades, atSwap: w.atSwap };
    });
    // The body faded out, then in; the bar was never faded and stayed fully drawn.
    expect(fades.map((fade) => fade.to)).toEqual([0, 1]);
    for (const fade of fades) expect(fade.on).toContain('body');
    // The new score came in only once the old one was (nearly) gone, so the two never showed together.
    expect(atSwap).not.toBeNull();
    expect(atSwap!.body).toBeLessThan(0.15);
    expect(atSwap!.bar).toBe(1);
  });
});

test.describe('menus and dialogs (W1, #214)', () => {
  test.use({ viewport: { width: 1280, height: 800 } });

  test('the ⋮ menu grows from its button in 150 ms', async ({ page }) => {
    await imported(page);
    await caughtOpening(page, '[role=menu]', () =>
      page.getByRole('button', { name: 'More options' }).click(),
    );
    const { seen, durations, easings } = await animationFrames(
      page,
      '[role=menu]',
      [0, 50, 75, 100, 150],
    );
    expect(durations).toEqual([150]);
    expect(easings).toEqual([EMPHASIZED]);
    const end = seen.at(-1)!;
    expect(seen[0]!.width / end.width).toBeCloseTo(0.95, 2);
    expect(seen[0]!.opacity).toBe(0);
    expect(end.opacity).toBe(1);
    for (let i = 1; i < seen.length; i++) {
      expect(seen[i]!.width).toBeGreaterThan(seen[i - 1]!.width);
      expect(seen[i]!.opacity).toBeGreaterThan(seen[i - 1]!.opacity);
    }
    // From the button: its top and its end, under the button, stay put.
    for (const frame of seen) {
      expect(frame.right).toBeCloseTo(end.right, 1);
      expect(frame.y).toBeCloseTo(end.y, 1);
    }
  });

  test("a filter chip's choices drop down from it in 150 ms, as the ⋮'s", async ({
    page,
  }, info) => {
    await withComposers(page, info.outputPath('composers.ntz'));
    const chip = page.getByRole('button', { name: /^Choose composer/ });
    await caughtOpening(page, '[role=menu]', () => chip.click());
    await expect(page.getByRole('dialog')).toHaveCount(0);
    const { seen, durations, easings } = await animationFrames(
      page,
      '[role=menu]',
      [0, 50, 75, 100, 150],
    );
    expect(durations).toEqual([150]);
    expect(easings).toEqual([EMPHASIZED]);
    const end = seen.at(-1)!;
    expect(seen[0]!.width / end.width).toBeCloseTo(0.95, 2);
    expect(seen[0]!.opacity).toBe(0);
    expect(end.opacity).toBe(1);
    for (let i = 1; i < seen.length; i++) {
      expect(seen[i]!.width).toBeGreaterThan(seen[i - 1]!.width);
      expect(seen[i]!.opacity).toBeGreaterThan(seen[i - 1]!.opacity);
    }
    // From the chip: under it, its start edge and its top staying put, within the window.
    const box = (await chip.boundingBox())!;
    expect(end.x).toBeCloseTo(box.x, 0);
    expect(end.y).toBeGreaterThanOrEqual(box.y + box.height);
    expect(end.y + end.height).toBeLessThanOrEqual(800);
    for (const frame of seen) {
      expect(frame.x).toBeCloseTo(end.x, 1);
      expect(frame.y).toBeCloseTo(end.y, 1);
    }
    // A choice closes it and narrows the list.
    await page.getByRole('menuitemradio').nth(1).click();
    await expect(page.getByRole('menu')).toHaveCount(0);
    await expect(chip).toHaveAttribute('aria-pressed', 'true');
  });

  test("the viewer's page menu grows from its button in 150 ms", async ({ page }) => {
    await imported(page);
    await page.locator('.groups li').first().click();
    await page.getByRole('button', { name: 'Open score' }).click();
    await caughtOpening(page, 'dialog.menu[open]', () =>
      page.getByRole('button', { name: 'Page layout and size' }).click(),
    );
    const { seen, durations } = await animationFrames(page, 'dialog.menu[open]', [0, 75, 150]);
    expect(durations).toEqual([150]);
    const end = seen.at(-1)!;
    expect(seen[0]!.width / end.width).toBeCloseTo(0.95, 2);
    expect(seen[0]!.opacity).toBe(0);
    for (const frame of seen) {
      expect(frame.right).toBeCloseTo(end.right, 1);
      expect(frame.y).toBeCloseTo(end.y, 1);
    }
  });

  test('a dialog fades and scales in where it stands', async ({ page }) => {
    await imported(page);
    await caughtOpening(page, 'dialog[open]', () =>
      page.getByRole('button', { name: 'Library', exact: true }).click(),
    );
    const { seen, durations, easings } = await animationFrames(
      page,
      'dialog[open]',
      [0, 55, 110, 165, 220],
    );
    expect(durations).toEqual([220]);
    expect(easings).toEqual([EMPHASIZED]);
    const end = seen.at(-1)!;
    expect(seen[0]!.width / end.width).toBeCloseTo(0.92, 2);
    expect(seen[0]!.opacity).toBe(0);
    expect(end.opacity).toBe(1);
    // It grows about its middle.
    for (const frame of seen) {
      expect(frame.x + frame.width / 2).toBeCloseTo(end.x + end.width / 2, 0);
      expect(frame.y + frame.height / 2).toBeCloseTo(end.y + end.height / 2, 0);
    }
  });

  test('a dialog fades and scales down where it stood as it closes', async ({ page }) => {
    await imported(page);
    await page.getByRole('button', { name: 'Library', exact: true }).click();
    const dialog = page.locator('dialog[open]');
    await expect(dialog).toBeVisible();
    await dialog.evaluate((el) => el.getAnimations().forEach((a) => a.finish()));
    const rest = (await dialog.boundingBox())!;
    await caughtLeaving(page, 'dialog.leaving', () =>
      dialog.getByRole('button', { name: 'Close' }).click(),
    );
    // The dialog itself is closed at once; what is seen leaving is its copy.
    await expect(page.locator('dialog[open]')).toHaveCount(0);
    const { seen, durations } = await animationFrames(
      page,
      'dialog.leaving',
      [0, 55, 110, 165, 220],
    );
    expect(durations).toEqual([220]);
    expect(seen[0]!.width).toBeCloseTo(rest.width, 0);
    expect(seen[0]!.opacity).toBe(1);
    expect(seen.at(-1)!.width / rest.width).toBeCloseTo(0.92, 2);
    expect(seen.at(-1)!.opacity).toBe(0);
    for (let i = 1; i < seen.length; i++) {
      expect(seen[i]!.width).toBeLessThan(seen[i - 1]!.width);
      expect(seen[i]!.opacity).toBeLessThan(seen[i - 1]!.opacity);
    }
    for (const frame of seen) {
      expect(frame.x + frame.width / 2).toBeCloseTo(rest.x + rest.width / 2, 0);
      expect(frame.y + frame.height / 2).toBeCloseTo(rest.y + rest.height / 2, 0);
    }
    await expect(page.locator('dialog.leaving')).toHaveCount(0);
    // The keyboard is back where it was.
    await expect(page.getByRole('button', { name: 'Library', exact: true })).toBeFocused();
  });

  test('the tour slides between its steps', async ({ page }) => {
    await keepTour(page);
    await imported(page);
    const tour = page.getByRole('dialog');
    await caughtOpening(page, 'dialog.tour .card', () =>
      tour.getByRole('button', { name: 'Next' }).click(),
    );
    await expect(tour).toHaveAccessibleName('Select several');
    const { seen, durations } = await animationFrames(
      page,
      'dialog.tour .card',
      [0, 55, 110, 165, 220],
    );
    expect(durations).toEqual([220]);
    const end = seen.at(-1)!;
    // The next step comes from the end, fading in.
    expect(seen[0]!.x).toBeCloseTo(end.x + 24, 0);
    expect(seen[0]!.opacity).toBe(0);
    for (let i = 1; i < seen.length; i++) expect(seen[i]!.x).toBeLessThan(seen[i - 1]!.x);
  });
});

test.describe('the choosers on a phone (#214)', () => {
  test.use({ viewport: { width: 390, height: 800 } });

  test('a chooser rises from the bottom edge in 220 ms and drops back in 120 ms', async ({
    page,
  }, info) => {
    await withComposers(page, info.outputPath('composers.ntz'));
    const chip = page.getByRole('button', { name: /^Choose composer/ });
    await caughtOpening(page, 'dialog[open]', () => chip.click());
    const { seen, durations, easings } = await animationFrames(
      page,
      'dialog[open]',
      [0, 55, 110, 165, 220],
    );
    expect(durations).toEqual([220]);
    expect(easings).toEqual([EMPHASIZED]);
    const end = seen.at(-1)!;
    expect(end.y + end.height).toBeCloseTo(800, 0);
    // Whole and opaque, from just below the window up to its place.
    expect(seen[0]!.y).toBeCloseTo(800, 0);
    for (let i = 1; i < seen.length; i++) expect(seen[i]!.y).toBeLessThan(seen[i - 1]!.y);
    for (const frame of seen) {
      expect(frame.opacity).toBe(1);
      expect(frame.width).toBe(end.width);
      expect(frame.x).toBe(end.x);
    }

    await caughtLeaving(page, 'dialog.leaving', () => page.keyboard.press('Escape'));
    await expect(page.locator('dialog[open]')).toHaveCount(0);
    const out = await animationFrames(page, 'dialog.leaving', [0, 40, 80, 120]);
    expect(out.durations).toEqual([120]);
    expect(out.seen[0]!.y).toBeCloseTo(end.y, 0);
    expect(out.seen.at(-1)!.y).toBeCloseTo(800, 0);
    for (let i = 1; i < out.seen.length; i++)
      expect(out.seen[i]!.y).toBeGreaterThan(out.seen[i - 1]!.y);
    for (const frame of out.seen) {
      expect(frame.opacity).toBe(1);
      expect(frame.x).toBe(end.x);
    }
    await expect(page.locator('dialog.leaving')).toHaveCount(0);
    await expect(chip).toBeFocused();
  });

  test.describe('under a finger', () => {
    test.use({ hasTouch: true });
    test.skip(({ browserName }) => browserName !== 'chromium', 'the touches go through CDP');

    /** A finger from (195, [from]) by each of [steps] px down, then let go unless [held]. */
    const finger = async (page: Page, from: number, steps: number[], held = false) => {
      const cdp = await page.context().newCDPSession(page);
      let y = from;
      const send = (type: 'touchStart' | 'touchMove' | 'touchEnd') =>
        cdp.send('Input.dispatchTouchEvent', {
          type,
          touchPoints: type === 'touchEnd' ? [] : [{ x: 195, y }],
        });
      await send('touchStart');
      for (const step of steps) {
        y += step;
        await send('touchMove');
      }
      if (!held) await send('touchEnd');
      return async () => void (await send('touchEnd'));
    };

    test('it follows the finger down and closes; a short pull springs back', async ({
      page,
    }, info) => {
      await withComposers(page, info.outputPath('composers.ntz'));
      const chip = page.getByRole('button', { name: /^Choose composer/ });
      await chip.click();
      const sheet = page.locator('dialog[open]');
      const settled = async () => {
        await sheet.evaluate((node) =>
          Promise.all(node.getAnimations().map((animation) => animation.finished)),
        );
        return (await sheet.boundingBox())!;
      };
      const at = await settled();

      // Pulled down and back up: it stays, where it was.
      await finger(page, at.y + 30, [30, 30, 30, -30, -30]);
      expect((await settled()).y).toBeCloseTo(at.y, 0);

      // By its handle: as far down as the finger, and gone once let go, dropping from there.
      const letGo = await finger(page, at.y + 30, [40, 40, 40], true);
      const pulled = (await sheet.boundingBox())!.y;
      expect(pulled).toBeGreaterThan(at.y + 90);
      expect(pulled).toBeLessThanOrEqual(at.y + 121);
      await caughtLeaving(page, 'dialog.leaving', letGo);
      await expect(sheet).toHaveCount(0);
      const out = await animationFrames(page, 'dialog.leaving', [0, 60, 120]);
      expect(out.seen[0]!.y).toBeCloseTo(pulled, 0);
      expect(out.seen.at(-1)!.y).toBeGreaterThanOrEqual(800);
      await expect(chip).toBeFocused();

      // Opened again it stands in its place; by its list, at the top, it closes too, and no row is chosen.
      await chip.click();
      expect((await settled()).y).toBeCloseTo(at.y, 0);
      await finger(page, at.y + 120, [40, 40, 40]);
      await expect(sheet).toHaveCount(0);
      await expect(chip).toBeVisible();
    });
  });

  test('with less motion it only fades in and out', async ({ page }, info) => {
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await withComposers(page, info.outputPath('composers.ntz'));
    await caughtOpening(page, 'dialog[open]', () =>
      page.getByRole('button', { name: /^Choose composer/ }).click(),
    );
    const into = await animationFrames(page, 'dialog[open]', [0, 110, 220]);
    for (const frame of into.seen) expect(frame.y).toBe(into.seen.at(-1)!.y);
    expect(into.seen[0]!.opacity).toBe(0);
    expect(into.seen.at(-1)!.opacity).toBe(1);

    await caughtLeaving(page, 'dialog.leaving', () => page.keyboard.press('Escape'));
    const out = await animationFrames(page, 'dialog.leaving', [0, 60, 120]);
    for (const frame of out.seen) expect(frame.y).toBe(out.seen[0]!.y);
    expect(out.seen[0]!.opacity).toBe(1);
    expect(out.seen.at(-1)!.opacity).toBe(0);
  });
});

test.describe('less motion: it all fades, nothing moves (W1, #214)', () => {
  test.use({ viewport: { width: 1280, height: 800 } });

  test('the score, the set and the sections only fade', async ({ page }) => {
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await holdTransitions(page);
    await imported(page);
    let count = 0;
    /** The next view transition, stepped: it may fade, never move. */
    const onlyFades = async () => {
      await held(page, ++count);
      const length = await transitionLength(page);
      const frames = [];
      for (const ms of [0, length / 2, length])
        frames.push(await transitionAt(page, ms, [OLD, NEW]));
      await release(page);
      for (const frame of frames)
        for (const drawn of Object.values(frame))
          expect(drawn).toMatchObject({ x: 0, y: 0, scale: 1 });
      expect(frames[0]![NEW]!.opacity).toBe(0);
      expect(frames.at(-1)![NEW]!.opacity).toBe(1);
    };

    await page.locator('.groups li').first().click();
    await page.getByRole('button', { name: 'Open score' }).click();
    await onlyFades();
    await page.getByRole('button', { name: 'Back' }).click();
    await onlyFades();
    await sectionButton(page, 'Recent').click();
    await onlyFades();
    const made = madeSet(page, 'Advent');
    for (let i = 0; i < 3; i++) await onlyFades();
    await made;
  });

  test('the pane, a menu and a dialog only fade', async ({ page }) => {
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await imported(page);
    await caughtOpening(page, 'aside.pane', () => page.locator('.groups li').first().click());
    const pane = await animationFrames(page, 'aside.pane', [0, 60, 120]);
    for (const frame of pane.seen) expect(frame.x).toBe(pane.seen.at(-1)!.x);
    expect(pane.seen[0]!.opacity).toBe(0);
    await caughtOpening(page, '[role=menu]', () =>
      page.getByRole('button', { name: 'More options' }).click(),
    );
    const menu = await animationFrames(page, '[role=menu]', [0, 60, 120]);
    for (const frame of menu.seen) expect(frame.width).toBe(menu.seen.at(-1)!.width);
    await page.keyboard.press('Escape');
    await caughtOpening(page, 'dialog[open]', () =>
      page.getByRole('button', { name: 'Library', exact: true }).click(),
    );
    const dialog = await animationFrames(page, 'dialog[open]', [0, 60, 120]);
    for (const frame of dialog.seen) expect(frame.width).toBe(dialog.seen.at(-1)!.width);
    expect(dialog.seen[0]!.opacity).toBe(0);
  });

  test("a filter chip's choices only fade in", async ({ page }, info) => {
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await withComposers(page, info.outputPath('composers.ntz'));
    await caughtOpening(page, '[role=menu]', () =>
      page.getByRole('button', { name: /^Choose composer/ }).click(),
    );
    const chooser = await animationFrames(page, '[role=menu]', [0, 60, 120]);
    for (const frame of chooser.seen) expect(frame.width).toBe(chooser.seen.at(-1)!.width);
    expect(chooser.seen[0]!.opacity).toBe(0);
  });

  test('the pane and a dialog only fade out', async ({ page }) => {
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await imported(page);
    await page.getByRole('button', { name: 'Library', exact: true }).click();
    const sheet = page.locator('dialog[open]');
    await sheet.evaluate((el) => el.getAnimations().forEach((a) => a.finish()));
    await caughtLeaving(page, 'dialog.leaving', () =>
      sheet.getByRole('button', { name: 'Close' }).click(),
    );
    const dialog = await animationFrames(page, 'dialog.leaving', [0, 110, 220]);
    for (const frame of dialog.seen) expect(frame.width).toBe(dialog.seen[0]!.width);
    expect(dialog.seen[0]!.opacity).toBe(1);
    expect(dialog.seen.at(-1)!.opacity).toBe(0);

    await page.locator('.groups li').first().click();
    const pane = page.locator('aside.pane');
    await expect(pane).toBeVisible();
    await pane.evaluate((el) => el.getAnimations().forEach((a) => a.finish()));
    await caughtLeaving(page, 'aside.pane', () =>
      page.getByRole('button', { name: 'Back to library' }).click(),
    );
    const out = await animationFrames(page, 'aside.pane', [0, 60, 120]);
    for (const frame of out.seen) expect(frame.x).toBe(out.seen[0]!.x);
    expect(out.seen[0]!.opacity).toBe(1);
    expect(out.seen.at(-1)!.opacity).toBe(0);
  });
});
