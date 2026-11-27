import { useEffect, useId, useState, type InputHTMLAttributes, type ReactNode, type SelectHTMLAttributes } from 'react';
import { useTranslation } from 'react-i18next';
import { ApiError } from '../api/client';

/** Labelled input with hint and error wired up for screen readers. */
export function Field({
  label,
  error,
  hint,
  ...props
}: InputHTMLAttributes<HTMLInputElement> & { label: string; error?: string; hint?: string }) {
  const id = useId();
  const describedBy = [hint ? `${id}-hint` : null, error ? `${id}-err` : null].filter(Boolean).join(' ') || undefined;
  return (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      <input id={id} aria-invalid={error ? true : undefined} aria-describedby={describedBy} {...props} />
      {hint && (
        <p id={`${id}-hint`} className="hint">
          {hint}
        </p>
      )}
      {error && (
        <p id={`${id}-err`} className="field-error" role="alert">
          {error}
        </p>
      )}
    </div>
  );
}

export function SelectField({
  label,
  children,
  ...props
}: SelectHTMLAttributes<HTMLSelectElement> & { label: string; children: ReactNode }) {
  const id = useId();
  return (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      <select id={id} {...props}>
        {children}
      </select>
    </div>
  );
}

export function Loading() {
  const { t } = useTranslation();
  return (
    <p className="state" role="status" aria-live="polite">
      {t('app.loading')}
    </p>
  );
}

export function Empty({ children }: { children?: ReactNode }) {
  const { t } = useTranslation();
  return <p className="state">{children ?? t('app.empty')}</p>;
}

/** Maps API errors to translated, user-facing messages, with a support reference. */
export function ErrorMessage({ error, onRetry }: { error: unknown; onRetry?: () => void }) {
  const { t, i18n } = useTranslation();
  if (!error) return null;
  let message = t('errors.generic');
  let ref: string | undefined;
  if (error instanceof ApiError) {
    ref = error.correlationId;
    const codeKey = `errors.codes.${error.code}`;
    message = i18n.exists(codeKey)
      ? t(codeKey)
      : error.code === 'NETWORK'
        ? t('errors.network')
        : error.status === 403
          ? t('errors.forbidden')
          : error.status === 404
            ? t('errors.notFound')
            : error.code === 'STALE_VERSION'
              ? t('errors.stale')
              : error.message || t('errors.generic');
  }
  return (
    <div className="alert alert-error" role="alert">
      <p>{message}</p>
      {ref && <p className="hint">{t('errors.reference', { id: ref })}</p>}
      {onRetry && (
        <button type="button" className="btn btn-secondary" onClick={onRetry}>
          {t('app.retry')}
        </button>
      )}
    </div>
  );
}

export function OfflineBanner() {
  const { t } = useTranslation();
  const [online, setOnline] = useState(typeof navigator === 'undefined' ? true : navigator.onLine);
  useEffect(() => {
    const on = () => setOnline(true);
    const off = () => setOnline(false);
    window.addEventListener('online', on);
    window.addEventListener('offline', off);
    return () => {
      window.removeEventListener('online', on);
      window.removeEventListener('offline', off);
    };
  }, []);
  if (online) return null;
  return (
    <div className="alert alert-warn" role="status">
      {t('app.offline')}
    </div>
  );
}

export function Pager({ page, totalPages, onPage }: { page: number; totalPages: number; onPage: (p: number) => void }) {
  const { t } = useTranslation();
  if (totalPages <= 1) return null;
  return (
    <nav className="pager" aria-label="pagination">
      <button type="button" className="btn btn-secondary" disabled={page <= 0} onClick={() => onPage(page - 1)}>
        {t('app.previous')}
      </button>
      <span>{t('app.pageOf', { page: page + 1, total: totalPages })}</span>
      <button type="button" className="btn btn-secondary" disabled={page + 1 >= totalPages} onClick={() => onPage(page + 1)}>
        {t('app.next')}
      </button>
    </nav>
  );
}
