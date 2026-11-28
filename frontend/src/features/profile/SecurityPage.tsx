import { useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { useNavigate } from 'react-router';
import { api } from '../../api/client';
import { useAuth } from '../../auth/AuthContext';
import { ErrorMessage, Field } from '../../components/common';
import { homePath } from '../../routes/homePath';

interface Setup {
  secret: string;
  otpauthUri: string;
}

/** Groups a Base32 key in fours so it can be typed into an authenticator app without mistakes. */
function grouped(secret: string) {
  return secret.replace(/(.{4})/g, '$1 ').trim();
}

/**
 * Two-step verification (ADR-0012): set-up with an authenticator app, one-time recovery codes, turning it off where
 * the role allows. Privileged users without a verified session are sent here before anything else.
 */
export function SecurityPage() {
  const { t } = useTranslation();
  const { me } = useAuth();
  const [codes, setCodes] = useState<string[] | null>(null);
  if (!me) return null;
  const mfa = me.mfa;

  return (
    <section>
      <h1>{t('mfa.title')}</h1>
      {mfa.required && !mfa.satisfied && !codes && (
        <div className="alert alert-warn" role="status">
          {t(mfa.enabled ? 'mfa.mustVerify' : 'mfa.mustEnrol')}
        </div>
      )}
      {codes ? (
        <RecoveryCodes codes={codes} onDone={() => setCodes(null)} />
      ) : mfa.enabled ? (
        <Enabled onCodes={setCodes} />
      ) : (
        <Enrol onCodes={setCodes} />
      )}
    </section>
  );
}

function Enrol({ onCodes }: { onCodes: (c: string[]) => void }) {
  const { t } = useTranslation();
  const { adoptToken } = useAuth();
  const [password, setPassword] = useState('');
  const [code, setCode] = useState('');
  const [setup, setSetup] = useState<Setup | null>(null);

  const start = useMutation({
    mutationFn: () => api<Setup>('/api/v1/me/mfa/setup', { method: 'POST', body: JSON.stringify({ password }) }),
    onSuccess: (s) => {
      setPassword('');
      setSetup(s);
    },
  });
  const confirm = useMutation({
    mutationFn: () =>
      api<{ recoveryCodes: string[]; accessToken: string }>('/api/v1/me/mfa/enable', {
        method: 'POST',
        body: JSON.stringify({ code: code.trim() }),
      }),
    onSuccess: async (r) => {
      onCodes(r.recoveryCodes);
      await adoptToken(r.accessToken);
    },
  });

  if (!setup) {
    return (
      <div className="panel">
        <h2>{t('mfa.enrolTitle')}</h2>
        <p>{t('mfa.enrolIntro')}</p>
        <form onSubmit={(e) => { e.preventDefault(); if (password) start.mutate(); }} noValidate>
          <Field label={t('auth.password')} type="password" autoComplete="current-password" value={password}
                 onChange={(e) => setPassword(e.target.value)} hint={t('mfa.passwordHint')} />
          <ErrorMessage error={start.error} />
          <button type="submit" className="btn btn-primary" disabled={start.isPending || !password}>
            {start.isPending ? t('app.loading') : t('mfa.start')}
          </button>
        </form>
      </div>
    );
  }

  return (
    <div className="panel">
      <h2>{t('mfa.enrolTitle')}</h2>
      <ol>
        <li>{t('mfa.step1')}</li>
        <li>
          {t('mfa.step2')}
          <p className="secret-key" aria-label={t('mfa.setupKey')}>{grouped(setup.secret)}</p>
          <p className="hint">
            <a href={setup.otpauthUri}>{t('mfa.openApp')}</a>
          </p>
        </li>
        <li>{t('mfa.step3')}</li>
      </ol>
      <form onSubmit={(e) => { e.preventDefault(); if (/^[0-9]{6}$/.test(code.trim())) confirm.mutate(); }} noValidate>
        <Field label={t('mfa.code')} autoComplete="one-time-code" inputMode="numeric" maxLength={6} value={code}
               onChange={(e) => setCode(e.target.value)} />
        <ErrorMessage error={confirm.error} />
        <button type="submit" className="btn btn-primary" disabled={confirm.isPending || !/^[0-9]{6}$/.test(code.trim())}>
          {confirm.isPending ? t('app.loading') : t('mfa.turnOn')}
        </button>
      </form>
    </div>
  );
}

function RecoveryCodes({ codes, onDone }: { codes: string[]; onDone: () => void }) {
  const { t } = useTranslation();
  const { me } = useAuth();
  const navigate = useNavigate();
  const download = () => {
    const blob = new Blob([t('mfa.codesFileHeader') + '\n\n' + codes.join('\n') + '\n'], { type: 'text/plain' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = 'myapartment-recovery-codes.txt';
    a.click();
    URL.revokeObjectURL(url);
  };
  return (
    <div className="panel">
      <h2>{t('mfa.codesTitle')}</h2>
      <p className="alert alert-ok" role="status">{t('mfa.enabledNow')}</p>
      <p>{t('mfa.codesHelp')}</p>
      <ul className="code-list" aria-label={t('mfa.codesTitle')}>
        {codes.map((c) => <li key={c}>{c}</li>)}
      </ul>
      <div className="actions">
        <button type="button" className="btn btn-secondary" onClick={download}>{t('mfa.downloadCodes')}</button>
        <button type="button" className="btn btn-primary" onClick={() => { onDone(); if (me) navigate(homePath(me)); }}>
          {t('mfa.savedCodes')}
        </button>
      </div>
    </div>
  );
}

function Enabled({ onCodes }: { onCodes: (c: string[]) => void }) {
  const { t, i18n } = useTranslation();
  const { me, reloadMe } = useAuth();
  const [code, setCode] = useState('');
  const [password, setPassword] = useState('');
  const [offCode, setOffCode] = useState('');
  const regenerate = useMutation({
    mutationFn: () =>
      api<{ recoveryCodes: string[] }>('/api/v1/me/mfa/recovery-codes', { method: 'POST', body: JSON.stringify({ code: code.trim() }) }),
    onSuccess: (r) => {
      setCode('');
      onCodes(r.recoveryCodes);
      void reloadMe();
    },
  });
  const disable = useMutation({
    mutationFn: () =>
      api<void>('/api/v1/me/mfa/disable', { method: 'POST', body: JSON.stringify({ password, code: offCode.trim() }) }),
    onSuccess: async () => {
      setPassword('');
      setOffCode('');
      await reloadMe();
    },
  });
  if (!me) return null;
  const since = me.mfa.enabledAt ? new Date(me.mfa.enabledAt).toLocaleDateString(i18n.language) : '';
  return (
    <>
      <div className="panel">
        <p className="alert alert-ok">{t('mfa.isOn', { date: since })}</p>
        <p>{t('mfa.codesRemaining', { count: me.mfa.recoveryCodesRemaining })}</p>
      </div>
      <div className="panel">
        <h2>{t('mfa.newCodesTitle')}</h2>
        <p>{t('mfa.newCodesHelp')}</p>
        <form onSubmit={(e) => { e.preventDefault(); regenerate.mutate(); }} noValidate>
          <Field label={t('mfa.code')} autoComplete="one-time-code" inputMode="numeric" maxLength={6} value={code}
                 onChange={(e) => setCode(e.target.value)} />
          <ErrorMessage error={regenerate.error} />
          <button type="submit" className="btn btn-secondary" disabled={regenerate.isPending || !/^[0-9]{6}$/.test(code.trim())}>
            {t('mfa.newCodes')}
          </button>
        </form>
      </div>
      <div className="panel">
        <h2>{t('mfa.turnOffTitle')}</h2>
        {me.mfa.required ? (
          <p>{t('mfa.requiredForRole')}</p>
        ) : (
          <form onSubmit={(e) => { e.preventDefault(); disable.mutate(); }} noValidate>
            <Field label={t('auth.password')} type="password" autoComplete="current-password" value={password}
                   onChange={(e) => setPassword(e.target.value)} />
            <Field label={t('mfa.code')} autoComplete="one-time-code" inputMode="numeric" maxLength={6} value={offCode}
                   onChange={(e) => setOffCode(e.target.value)} />
            <ErrorMessage error={disable.error} />
            <button type="submit" className="btn btn-secondary" disabled={disable.isPending || !password || !/^[0-9]{6}$/.test(offCode.trim())}>
              {t('mfa.turnOff')}
            </button>
          </form>
        )}
      </div>
    </>
  );
}
