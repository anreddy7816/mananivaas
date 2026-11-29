/**
 * Light/dark theme. The choice (not sensitive) is remembered in localStorage; without a choice the
 * device setting is followed. The theme is applied as `data-theme` on <html> before the first render.
 */
export type Theme = 'light' | 'dark';

const THEME_KEY = 'ma.theme';
const listeners = new Set<() => void>();

function darkQuery(): MediaQueryList | null {
  return typeof window !== 'undefined' && typeof window.matchMedia === 'function'
    ? window.matchMedia('(prefers-color-scheme: dark)')
    : null;
}

function storedTheme(): Theme | null {
  try {
    const v = localStorage.getItem(THEME_KEY);
    return v === 'light' || v === 'dark' ? v : null;
  } catch {
    return null;
  }
}

function resolveTheme(): Theme {
  return storedTheme() ?? (darkQuery()?.matches ? 'dark' : 'light');
}

function apply(theme: Theme) {
  document.documentElement.setAttribute('data-theme', theme);
  listeners.forEach((l) => l());
}

export function currentTheme(): Theme {
  return document.documentElement.getAttribute('data-theme') === 'dark' ? 'dark' : 'light';
}

export function setTheme(theme: Theme) {
  try {
    localStorage.setItem(THEME_KEY, theme);
  } catch {
    // storage unavailable: the choice lasts for this page only
  }
  apply(theme);
}

export function subscribeTheme(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

/** Called once from main.tsx before rendering. */
export function initTheme() {
  apply(resolveTheme());
  const q = darkQuery();
  const onChange = () => {
    if (!storedTheme()) apply(resolveTheme());
  };
  if (q) {
    if (typeof q.addEventListener === 'function') q.addEventListener('change', onChange);
    else q.addListener(onChange); // Safari < 14
  }
}
