import type { Action } from './core/types';

/**
 * Tells the core the browser's language, now and whenever it changes (#225): while the language setting follows the
 * browser, the core shows the library's section and tag names in English unless it is Polish (SetSystemLanguage).
 * Returns the function that stops listening.
 */
export function watchSystemLanguage(send: (action: Action) => void): () => void {
  const report = () =>
    send({ type: 'SetSystemLanguage', tag: navigator.languages[0] ?? navigator.language });
  report();
  window.addEventListener('languagechange', report);
  return () => window.removeEventListener('languagechange', report);
}
