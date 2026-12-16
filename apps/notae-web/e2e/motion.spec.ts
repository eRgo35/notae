// The screen changes of the W4 motion spec (#166): shared axis, 90 ms out and 220 ms in with a 24 px slide, and a
// 120 ms fade only when the system asks for reduced motion. Chromium only: the animations are read off the view
// transition, which the test watches start.
import { expect, test, type Page } from './fixtures';
import { SAMPLES_PATH } from './samples';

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
