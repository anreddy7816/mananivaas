import { useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router';
import { api } from '../../api/client';
import type { Me } from '../../api/types';
import { useAuth } from '../../auth/AuthContext';
import { ErrorMessage } from '../../components/common';
import { LanguageSwitch } from '../../components/LanguageSwitch';

/** Supporting screen: own profile, language, reminder opt-out and how to install the app (PWA). */
export function ProfilePage() {
  const { t } = useTranslation();
  const { me, reloadMe } = useAuth();
  const [saved, setSaved] = useState(false);
  const save = useMutation({
    mutationFn: (optOut: boolean) =>
      api<Me>('/api/v1/me/preferences', { method: 'PATCH', body: JSON.stringify({ remindersOptOut: optOut }) }),
    onSuccess: async () => { setSaved(true); await reloadMe(); },
  });
  if (!me) return null;
  return (
    <section>
      <h1>{t('profile.title')}</h1>
      <dl className="kv">
        <dt>{t('members.name')}</dt><dd>{me.fullName}</dd>
        {me.email && (<><dt>{t('members.email')}</dt><dd>{me.email}</dd></>)}
        {me.mobile && (<><dt>{t('members.mobile')}</dt><dd>{me.mobile}</dd></>)}
      </dl>
      <div className="panel">
        <LanguageSwitch />
      </div>
      <div className="panel">
        <h2>{t('profile.reminders')}</h2>
        <label className="checkbox">
          <input type="checkbox" checked={me.remindersOptOut} disabled={save.isPending}
                 onChange={(e) => { setSaved(false); save.mutate(e.target.checked); }} />
          <span>{t('profile.optOut')}</span>
        </label>
        <p className="hint">{t('profile.optOutHint')}</p>
        {saved && <p className="alert alert-ok" role="status">{t('app.saved')}</p>}
        <ErrorMessage error={save.error} />
      </div>
      <div className="panel">
        <h2>{t('mfa.title')}</h2>
        <p>{t(me.mfa?.enabled ? 'mfa.statusOn' : 'mfa.statusOff')}</p>
        <Link to="/security" className="btn btn-secondary">{t('mfa.manage')}</Link>
      </div>
      <div className="panel">
        <h2>{t('profile.install')}</h2>
        <p>{t('profile.installAndroid')}</p>
        <p>{t('profile.installIos')}</p>
        <p className="hint">{t('profile.installPrivacy')}</p>
      </div>
    </section>
  );
}
