import { useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import { ErrorMessage, Field } from '../../components/common';

/** Platform operator: reset two-step verification for a user who lost their phone and recovery codes. */
export function MfaReset() {
  const { t } = useTranslation();
  const [identifier, setIdentifier] = useState('');
  const [confirmed, setConfirmed] = useState(false);
  const [done, setDone] = useState(false);
  const reset = useMutation({
    mutationFn: () => api<void>('/api/v1/platform/mfa-resets', { method: 'POST', body: JSON.stringify({ identifier: identifier.trim() }) }),
    onSuccess: () => {
      setDone(true);
      setIdentifier('');
      setConfirmed(false);
    },
  });
  return (
    <div className="panel">
      <h2>{t('mfaReset.title')}</h2>
      <p>{t('mfaReset.help')}</p>
      <form onSubmit={(e) => { e.preventDefault(); setDone(false); reset.mutate(); }} noValidate>
        <Field label={t('auth.identifier')} value={identifier} onChange={(e) => setIdentifier(e.target.value)} autoComplete="off" />
        <label className="checkbox">
          <input type="checkbox" checked={confirmed} onChange={(e) => setConfirmed(e.target.checked)} />
          <span>{t('mfaReset.confirm')}</span>
        </label>
        <ErrorMessage error={reset.error} />
        {done && <p className="alert alert-ok" role="status">{t('mfaReset.done')}</p>}
        <button type="submit" className="btn btn-secondary" disabled={reset.isPending || !confirmed || !identifier.trim()}>
          {t('mfaReset.submit')}
        </button>
      </form>
    </div>
  );
}
