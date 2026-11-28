import i18n from 'i18next';
import { initReactI18next } from 'react-i18next';
import en from './en-IN.json';

export const SUPPORTED_LOCALES = ['en-IN', 'te-IN'] as const;
export type SupportedLocale = (typeof SUPPORTED_LOCALES)[number];

/**
 * The chosen language is persisted server-side per user (PATCH /me/preferences). Before sign-in
 * we remember only the language choice (not sensitive) in localStorage.
 */
const LANG_KEY = 'ma.lang';

export function initialLocale(): SupportedLocale {
  try {
    const saved = localStorage.getItem(LANG_KEY);
    if (saved === 'en-IN' || saved === 'te-IN') return saved;
  } catch {
    // storage unavailable
  }
  return 'en-IN';
}

/** Set when the user picks a language before signing in; that choice then wins over the stored profile value. */
let chosenBeforeLogin: SupportedLocale | null = null;

export function choosePreLoginLocale(locale: SupportedLocale) {
  chosenBeforeLogin = locale;
  rememberLocale(locale);
}

export function takePreLoginChoice(): SupportedLocale | null {
  const c = chosenBeforeLogin;
  chosenBeforeLogin = null;
  return c;
}

export function rememberLocale(locale: SupportedLocale) {
  try {
    localStorage.setItem(LANG_KEY, locale);
  } catch {
    // ignore
  }
  document.documentElement.lang = locale;
  void loadLocale(locale).then(() => i18n.changeLanguage(locale));
}

/**
 * English is bundled (it is also the fallback); Telugu is fetched on first use so English-only users
 * do not download it, which keeps the initial bundle small.
 */
export async function loadLocale(locale: SupportedLocale): Promise<void> {
  if (locale === 'te-IN' && !i18n.hasResourceBundle('te-IN', 'translation')) {
    const te = (await import('./te-IN.json')).default;
    i18n.addResourceBundle('te-IN', 'translation', te, true, true);
  }
}

void i18n.use(initReactI18next).init({
  resources: { 'en-IN': { translation: en } },
  lng: 'en-IN',
  fallbackLng: 'en-IN',
  interpolation: { escapeValue: false }, // React escapes
  returnNull: false,
});

const startLocale = initialLocale();
if (startLocale !== 'en-IN') {
  void loadLocale(startLocale).then(() => i18n.changeLanguage(startLocale));
}

export default i18n;
