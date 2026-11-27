import { useId } from 'react';
import { useTranslation } from 'react-i18next';
import { api } from '../api/client';
import { useAuth } from '../auth/AuthContext';
import { choosePreLoginLocale, rememberLocale, SUPPORTED_LOCALES, type SupportedLocale } from '../i18n';

/** Visible on the login page and in the app header (spec §9). Persists per user when signed in. */
export function LanguageSwitch() {
  const { t, i18n } = useTranslation();
  const { status } = useAuth();
  const id = useId();

  async function change(locale: SupportedLocale) {
    if (status !== 'authenticated') {
      choosePreLoginLocale(locale);
      return;
    }
    rememberLocale(locale);
    {
      try {
        await api('/api/v1/me/preferences', { method: 'PATCH', body: JSON.stringify({ locale }) });
      } catch {
        // UI language already switched; preference will be retried on next change
      }
    }
  }

  return (
    <div className="lang-switch">
      <label htmlFor={id}>{t('lang.label')}</label>
      <select id={id} value={i18n.language} onChange={(e) => change(e.target.value as SupportedLocale)}>
        {SUPPORTED_LOCALES.map((l) => (
          <option key={l} value={l} lang={l}>
            {t(`lang.${l}`)}
          </option>
        ))}
      </select>
    </div>
  );
}
