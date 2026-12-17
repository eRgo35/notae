import { mount } from 'svelte';
import App from './App.svelte';
import './look.css';

const target = document.getElementById('app');
if (target === null) throw new Error('index.html has no #app');

/** The app's stylesheet loaded, or failed to; at once when there is none to wait for (the dev server injects it). */
function styled(): Promise<void> {
  const link = document.querySelector<HTMLLinkElement>('link[rel=stylesheet]');
  // A sheet: loaded. A finished request without one: it failed before this ran, and no event will come.
  if (link === null || link.sheet !== null || performance.getEntriesByName(link.href).length > 0)
    return Promise.resolve();
  return new Promise((done) => {
    link.addEventListener('load', () => done(), { once: true });
    link.addEventListener('error', () => done(), { once: true });
  });
}

/**
 * index.html's splash gives way to the app's loading screen, which looks the same (#177): both in one task, so no
 * frame shows neither, and the progress line goes on from where the splash's was.
 */
function start(app: HTMLElement): void {
  const line = (root: ParentNode) =>
    root.querySelector('.splash-line')?.getAnimations({ subtree: true }) ?? [];
  const time = line(app)[0]?.currentTime ?? null;
  app.replaceChildren();
  mount(App, { target: app });
  if (time !== null) for (const animation of line(app)) animation.currentTime = time;
}

// The stylesheet comes after the splash (vite.config.ts), so the splash paints without it. Chrome and Firefox run this
// script only once it is in; WebKit does not wait, and an app laid out unstyled keeps wrong measures.
void styled().then(() => start(target));
