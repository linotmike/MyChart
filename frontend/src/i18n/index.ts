import { am } from './am';

/** Patient-facing language. English is the source text; Amharic falls back to English for anything untranslated. */
export type Lang = 'en' | 'am';
export const LANGUAGE_EVENT = 'mychart:language';
const KEY = 'mychart.language';

function stored(): Lang {
  try {
    return window.localStorage.getItem(KEY) === 'am' ? 'am' : 'en';
  } catch {
    return 'en';
  }
}

let current: Lang = stored();

export const language = (): Lang => current;

export function setLanguage(next: Lang) {
  current = next;
  try {
    window.localStorage.setItem(KEY, next);
  } catch {
    // Private browsing: the choice lasts for this visit only.
  }
  document.documentElement.lang = next;
  window.dispatchEvent(new Event(LANGUAGE_EVENT));
}

/** Translates English source text. {name} placeholders are replaced from vars. */
export function t(text: string, vars?: Record<string, string | number>): string {
  let out = current === 'am' ? am[text] ?? text : text;
  if (vars) for (const [name, value] of Object.entries(vars)) out = out.split(`{${name}}`).join(String(value));
  return out;
}

/** Dates in Amharic use the Ethiopian calendar, as people there read them. */
export const dateLocale = () => (current === 'am' ? 'am-ET-u-ca-ethiopic' : 'en-US');
export const numberLocale = () => (current === 'am' ? 'am-ET' : 'en-ET');
