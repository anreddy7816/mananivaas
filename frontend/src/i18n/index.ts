import i18n from 'i18next';
import { initReactI18next } from 'react-i18next';
import en from './en-IN.json';
import te from './te-IN.json';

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
  void i18n.changeLanguage(locale);
}

void i18n.use(initReactI18next).init({
  resources: { 'en-IN': { translation: en }, 'te-IN': { translation: te } },
  lng: initialLocale(),
  fallbackLng: 'en-IN',
  interpolation: { escapeValue: false }, // React escapes
  returnNull: false,
});

export default i18n;
