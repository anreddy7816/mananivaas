import { useCallback, useRef } from 'react';
import { useParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { formatInr } from '../../lib/format';

/** `/api/v1/apartments/{id}` for the society in the URL. */
export function useApiBase(): string {
  const { apartmentId } = useParams();
  return `/api/v1/apartments/${apartmentId}`;
}

/** Renders a decimal string as INR. Negative amounts (credits, reversals) are marked for styling. */
export function Money({ value, strong }: { value: string | null | undefined; strong?: boolean }) {
  const text = formatInr(value);
  const negative = typeof value === 'string' && value.trim().startsWith('-');
  const cls = ['money', negative ? 'money-neg' : '', strong ? 'money-strong' : ''].filter(Boolean).join(' ');
  return <span className={cls}>{text}</span>;
}

/** True when a decimal string is exactly zero ("0", "0.00", "-0.00"). No float conversion. */
export function isZero(value: string | null | undefined): boolean {
  return !value || /^-?0+(\.0+)?$/.test(value.trim());
}

/** Positive INR amount with at most two decimals, e.g. "2500" or "2500.50". */
export const MONEY_PATTERN = /^(?!0+(\.0{1,2})?$)\d{1,13}(\.\d{1,2})?$/;
/** Signed variant for adjustments ("-500.00" = credit). */
export const SIGNED_MONEY_PATTERN = /^-?(?!0+(\.0{1,2})?$)\d{1,13}(\.\d{1,2})?$/;

/**
 * One Idempotency-Key per logical submission: it survives retries of the same form (so a timeout
 * followed by "Try again" cannot record twice) and is renewed only after a success.
 */
export function useIdempotencyKey(): [() => string, () => void] {
  const ref = useRef<string | null>(null);
  const current = useCallback(() => {
    if (!ref.current) ref.current = crypto.randomUUID();
    return ref.current;
  }, []);
  const renew = useCallback(() => {
    ref.current = null;
  }, []);
  return [current, renew];
}

/** Today's date in India (YYYY-MM-DD), independent of the device time zone. */
export function todayIst(): string {
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Kolkata' }).format(new Date());
}

/** First day of the month of an ISO date, shifted by `offset` months. */
export function periodStart(iso: string, offset = 0): string {
  const [y, m] = iso.split('-').map(Number);
  const d = new Date(Date.UTC(y, m - 1 + offset, 1));
  return d.toISOString().slice(0, 10);
}

export function formatPeriod(iso: string, locale: string): string {
  return new Intl.DateTimeFormat(locale, { month: 'long', year: 'numeric', timeZone: 'UTC' }).format(new Date(`${iso}T00:00:00Z`));
}

type BadgeTone = 'ok' | 'warn' | 'bad' | 'muted' | 'info';

const TONES: Record<string, BadgeTone> = {
  PAID: 'ok',
  CONFIRMED: 'ok',
  APPLIED: 'ok',
  CREDIT: 'info',
  PARTIALLY_PAID: 'warn',
  PENDING_CONFIRMATION: 'warn',
  PLANNED: 'warn',
  DUE: 'warn',
  ISSUED: 'warn',
  OVERDUE: 'bad',
  REJECTED: 'bad',
  REVERSED: 'bad',
  VOIDED: 'muted',
  // M3
  PARTIALLY_REFUNDED: 'warn',
  REFUNDED: 'bad',
  CREATED: 'warn',
  FAILED: 'bad',
  EXPIRED: 'muted',
  RECORDED: 'ok',
  DISCREPANCY: 'bad',
  SUGGESTED: 'info',
  AMBIGUOUS: 'warn',
  UNMATCHED: 'warn',
  MATCHED: 'ok',
  IGNORED: 'muted',
  PROCESSED: 'ok',
  RETRY: 'warn',
  NEEDS_REVIEW: 'bad',
  DEAD: 'bad',
  ACTIVE: 'ok',
  SUSPENDED: 'bad',
  NEW: 'info',
  DUPLICATE: 'muted',
  ERROR: 'bad',
};

/** Status chip with a translated label; colour is never the only signal (text is always shown). */
export function StatusBadge({ status }: { status: string }) {
  const { t } = useTranslation();
  return <span className={`badge badge-${TONES[status] ?? 'muted'}`}>{t(`status.${status}`)}</span>;
}
