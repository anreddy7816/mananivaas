/**
 * Money arrives from the API as decimal strings ("125000.00"). We never convert to a JS number for
 * arithmetic; formatting splits the string so precision is preserved, then applies Indian digit
 * grouping (1,25,000.00).
 */
export function formatInr(amount: string | null | undefined): string {
  if (amount === null || amount === undefined || amount === '') return '—';
  const m = /^(-?)(\d+)(?:\.(\d{1,2}))?$/.exec(amount.trim());
  if (!m) return amount;
  const [, sign, intPart, frac = ''] = m;
  const paise = (frac + '00').slice(0, 2);
  const grouped = groupIndian(intPart.replace(/^0+(?=\d)/, ''));
  return `${sign}₹${grouped}.${paise}`;
}

export function groupIndian(digits: string): string {
  if (digits.length <= 3) return digits;
  const last3 = digits.slice(-3);
  const rest = digits.slice(0, -3);
  return rest.replace(/\B(?=(\d{2})+(?!\d))/g, ',') + ',' + last3;
}

export function formatDate(iso: string | null | undefined, locale: string): string {
  if (!iso) return '—';
  const d = new Date(iso.length === 10 ? `${iso}T00:00:00+05:30` : iso);
  return new Intl.DateTimeFormat(locale, { dateStyle: 'medium', timeZone: 'Asia/Kolkata' }).format(d);
}
