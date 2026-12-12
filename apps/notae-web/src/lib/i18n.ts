// The app's texts in the user's language: t() for strings, tp() for plurals. Polish falls back to
// English for any text without a translation.
import { en, pl, type Plural, type PluralKey, type StringKey } from './strings.gen';

export type Language = 'en' | 'pl';

let current: Language | undefined;

/** Polish when `languages` names Polish before English, else English. */
export function languageFor(languages: readonly string[]): Language {
  for (const tag of languages) {
    const primary = tag.toLowerCase().split('-')[0];
    if (primary === 'pl' || primary === 'en') return primary;
  }
  return 'en';
}

export function language(): Language {
  current ??= languageFor(navigator.languages);
  return current;
}

/** Overrides the language taken from the browser; for tests. */
export function setLanguage(next: Language): void {
  current = next;
}

export function t(key: StringKey, ...args: (string | number)[]): string {
  const text = (language() === 'pl' ? pl[key] : undefined) ?? en[key];
  return format(text, args);
}

/** `%d` takes `count` when no `args` are given. */
export function tp(key: PluralKey, count: number, ...args: (string | number)[]): string {
  const lang = language();
  const forms: Plural = (lang === 'pl' ? pl[key] : undefined) ?? en[key];
  const text = forms[new Intl.PluralRules(lang).select(count)] ?? forms.other ?? '';
  return format(text, args.length === 0 ? [count] : args);
}

/** Fills `%s`/`%d` in order, `%N$s`/`%N$d` by position, and `%%`. */
function format(text: string, args: (string | number)[]): string {
  let next = 0;
  return text.replace(/%%|%(?:([1-9]\d*)\$)?[sd]/g, (token, position: string | undefined) => {
    if (token === '%%') return '%';
    const index = position === undefined ? next++ : Number(position) - 1;
    return String(args[index] ?? '');
  });
}
