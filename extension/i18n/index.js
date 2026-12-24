// Localization for PettiBox for Chrome. Mirrors AppLocale.kt (System + 17 languages)
// and CategoryPalette.displayName (untouched starter collection names localize
// without altering their stored sync names).

// Imported statically: an extension service worker may not load modules on demand,
// and the background worker needs these for menus and the badge.
import { BROWSER_NAME } from '../browser.js';
import en from './locales/en.js';
import es from './locales/es.js';
import de from './locales/de.js';
import fr from './locales/fr.js';
import id from './locales/id.js';
import tr from './locales/tr.js';
import ja from './locales/ja.js';
import hi from './locales/hi.js';
import ar from './locales/ar.js';
import ptBR from './locales/pt-BR.js';
import ru from './locales/ru.js';
import vi from './locales/vi.js';
import bn from './locales/bn.js';
import te from './locales/te.js';
import ta from './locales/ta.js';
import el from './locales/el.js';
import ml from './locales/ml.js';

export const LANGUAGES = [
  { tag: '', name: 'System' },
  { tag: 'en', name: 'English' },
  { tag: 'es', name: 'Español' },
  { tag: 'de', name: 'Deutsch' },
  { tag: 'fr', name: 'Français' },
  { tag: 'id', name: 'Bahasa Indonesia' },
  { tag: 'tr', name: 'Türkçe' },
  { tag: 'ja', name: '日本語' },
  { tag: 'hi', name: 'हिन्दी' },
  { tag: 'ar', name: 'العربية' },
  { tag: 'pt-BR', name: 'Português (Brasil)' },
  { tag: 'ru', name: 'Русский' },
  { tag: 'vi', name: 'Tiếng Việt' },
  { tag: 'bn', name: 'বাংলা' },
  { tag: 'te', name: 'తెలుగు' },
  { tag: 'ta', name: 'தமிழ்' },
  { tag: 'el', name: 'Ελληνικά' },
  { tag: 'ml', name: 'മലയാളം' },
];

export const SUPPORTED_CODES = LANGUAGES.map((l) => l.tag).filter(Boolean);
export const THEMES = ['system', 'light', 'dark'];

/** Starter collection id -> default English name (matches CategoryPalette.Defaults). */
export const STARTER_DEFAULTS = {
  recipes: 'Recipes',
  travel: 'Travel',
  fitness: 'Fitness',
  style: 'Style',
  home: 'Home',
  beauty: 'Beauty',
  read_later: 'Read Later',
  finance: 'Finance',
  music: 'Music',
  books: 'Books',
  food_spots: 'Food Spots',
  shopping: 'Shopping',
  work: 'Work',
  ideas: 'Ideas',
  watch: 'Watch',
  learning: 'Learning',
  health: 'Health',
  docs: 'Docs',
  personal: 'Personal',
  tech: 'Tech',
  design: 'Design',
  gifts: 'Gifts',
  places: 'Places',
  kids: 'Kids',
};

const LOCALES = { 'en': en, 'es': es, 'de': de, 'fr': fr, 'id': id, 'tr': tr, 'ja': ja, 'hi': hi, 'ar': ar, 'pt-BR': ptBR, 'ru': ru, 'vi': vi, 'bn': bn, 'te': te, 'ta': ta, 'el': el, 'ml': ml };
let activeTag = '';
let activeCode = 'en';
let activeMessages = en;

export function matchSupported(tag) {
  const raw = String(tag ?? '').trim().replace(/_/g, '-');
  if (!raw) return 'en';
  const exact = SUPPORTED_CODES.find((c) => c.toLowerCase() === raw.toLowerCase());
  if (exact) return exact;
  const base = raw.split('-')[0].toLowerCase();
  if (base === 'pt') return 'pt-BR';
  if (base === 'in') return 'id';
  return SUPPORTED_CODES.find((c) => c.toLowerCase() === base) ?? 'en';
}

export function browserLocale() {
  try {
    const ui = globalThis.chrome?.i18n?.getUILanguage?.();
    if (ui) return ui;
  } catch { /* ignore */ }
  return globalThis.navigator?.language || 'en';
}

export function resolveLang(tag = '') {
  return tag ? matchSupported(tag) : matchSupported(browserLocale());
}

export function isRtl(code = activeCode) {
  return code === 'ar';
}

export function currentTag() {
  return activeTag;
}

export function currentCode() {
  return activeCode;
}

export async function loadLocale(code) {
  return LOCALES[matchSupported(code)] ?? en;
}

export async function setLanguage(tag = '') {
  const normalized = tag ? matchSupported(tag) : '';
  const code = resolveLang(normalized);
  const msgs = await loadLocale(code).catch(() => en);
  activeTag = normalized;
  activeCode = code;
  activeMessages = msgs;
  if (typeof document !== 'undefined' && document.documentElement) {
    document.documentElement.lang = code;
    document.documentElement.dir = isRtl(code) ? 'rtl' : 'ltr';
  }
  return code;
}

export function applyTheme(theme = 'system') {
  if (typeof document === 'undefined' || !document.documentElement) return;
  const mode = THEMES.includes(theme) ? theme : 'system';
  if (mode === 'system') delete document.documentElement.dataset.theme;
  else document.documentElement.dataset.theme = mode;
}

export function effectiveTheme(theme = 'system') {
  if (theme === 'dark' || theme === 'light') return theme;
  return globalThis.matchMedia?.('(prefers-color-scheme: dark)')?.matches ? 'dark' : 'light';
}

export async function init(tag) {
  let chosen = tag;
  let theme = 'system';
  try {
    const got = await globalThis.chrome?.storage?.local?.get?.(['meta']);
    if (chosen === undefined) chosen = got?.meta?.lang ?? '';
    theme = got?.meta?.theme ?? 'system';
  } catch {
    if (chosen === undefined) chosen = '';
  }
  applyTheme(theme);
  const code = await setLanguage(chosen);
  if (typeof document !== 'undefined') applyDom(document);
  return code;
}

export function t(key, vars = null) {
  let str = activeMessages[key] ?? en[key] ?? key;
  if (key === 'where_pc') str = str.replaceAll('Chrome', BROWSER_NAME); // "inside Chrome", in every language
  if (vars) {
    for (const [k, v] of Object.entries(vars)) {
      str = str.replaceAll(`{${k}}`, String(v ?? ''));
    }
  }
  return str;
}

/**
 * Display name for a collection: localizes untouched starter collections
 * without modifying their stored name, matching CategoryPalette.displayName.
 */
export function collectionDisplayName(col) {
  if (!col) return '';
  const def = STARTER_DEFAULTS[col.id];
  if (def && col.name === def) return t(`starter_${col.id}`);
  return col.name;
}

/** Applies data-i18n* attributes to static DOM nodes. */
export function applyDom(root = document) {
  if (!root?.querySelectorAll) return;
  for (const node of root.querySelectorAll('[data-i18n]')) {
    node.textContent = t(node.dataset.i18n);
  }
  for (const node of root.querySelectorAll('[data-i18n-placeholder]')) {
    node.placeholder = t(node.dataset.i18nPlaceholder);
  }
  for (const node of root.querySelectorAll('[data-i18n-title]')) {
    node.title = t(node.dataset.i18nTitle);
  }
  for (const node of root.querySelectorAll('[data-i18n-aria]')) {
    node.setAttribute('aria-label', t(node.dataset.i18nAria));
  }
}
