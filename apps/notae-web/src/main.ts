import { mount } from 'svelte';
import App from './App.svelte';
import { language } from './lib/i18n';
import './look.css';

document.documentElement.lang = language();

const target = document.getElementById('app');
if (target === null) throw new Error('index.html has no #app');
mount(App, { target });
