import { useSyncExternalStore } from 'react';
import { useTranslation } from 'react-i18next';
import { currentTheme, setTheme, subscribeTheme } from '../lib/theme';

/** Light/dark switch shown in the app header and on the sign-in pages. */
export function ThemeToggle() {
  const { t } = useTranslation();
  const theme = useSyncExternalStore(subscribeTheme, currentTheme, () => 'light' as const);
  const dark = theme === 'dark';

  return (
    <button
      type="button"
      role="switch"
      aria-checked={dark}
      className="theme-toggle"
      title={t('theme.dark')}
      onClick={() => setTheme(dark ? 'light' : 'dark')}
    >
      <span className="sr-only">{t('theme.dark')}</span>
      <span className="theme-toggle-track" aria-hidden="true">
        <span className="theme-toggle-knob" />
      </span>
    </button>
  );
}
