import { mount } from 'svelte';
import App from './App.svelte';
import './look.css';

const target = document.getElementById('app');
if (target === null) throw new Error('index.html has no #app');
// index.html's splash gives way to the app's loading screen, which looks the same (#177): both in one task, so no
// frame shows neither, and the progress line goes on from where the splash's was.
const line = (root: ParentNode) =>
  root.querySelector('.splash-line')?.getAnimations({ subtree: true }) ?? [];
const time = line(target)[0]?.currentTime ?? null;
target.replaceChildren();
mount(App, { target });
if (time !== null) for (const animation of line(target)) animation.currentTime = time;
