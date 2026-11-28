import { useEffect, useMemo, useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import type { InvoiceSummary, OnlineAvailability, Page, PaymentOrder, PaymentQuote } from '../../api/types';
import { Empty, ErrorMessage, Field, Loading, SelectField } from '../../components/common';
import { useMembership } from '../../components/Layout';
import { formatDate } from '../../lib/format';
import { openRazorpayCheckout } from './razorpayCheckout';
import { formatPeriod, isZero, Money, MONEY_PATTERN, useApiBase, useIdempotencyKey } from '../billing/shared';

/**
 * Screen 3 (/resident/pay): choose bills, optionally a partial amount, see the server's allocation,
 * then go to hosted checkout. The server quotes every total (the browser never adds money up) and
 * creates the order with an Idempotency-Key, so a double tap or retry cannot create two orders.
 */
export function ResidentPayPage() {
  const { t, i18n } = useTranslation();
  const { apartmentId } = useParams();
  const [params, setParams] = useSearchParams();
  const navigate = useNavigate();
  const membership = useMembership();
  const base = useApiBase();
  const flats = membership?.flats ?? [];
  const flatId = params.get('flat') ?? flats[0]?.flatId ?? '';
  const [selected, setSelected] = useState<string[] | null>(null);
  const [amount, setAmount] = useState('');
  const [key, renewKey] = useIdempotencyKey();

  const availability = useQuery({
    queryKey: ['online-availability', apartmentId],
    queryFn: () => api<OnlineAvailability>(`${base}/online-payments/availability`),
  });
  const invoices = useQuery({
    queryKey: ['invoices', apartmentId, 'pay', flatId],
    enabled: !!flatId,
    queryFn: () => api<Page<InvoiceSummary>>(`${base}/invoices?flatId=${flatId}&size=50`),
  });
  const open = useMemo(
    () => (invoices.data?.items ?? []).filter((i) => !isZero(i.outstanding)).sort((a, b) => a.dueDate.localeCompare(b.dueDate)),
    [invoices.data],
  );
  const chosen = selected ?? open.map((i) => i.id);
  useEffect(() => {
    setSelected(null);
    setAmount('');
  }, [flatId]);

  const amountValid = amount === '' || MONEY_PATTERN.test(amount);
  const quote = useQuery({
    queryKey: ['payment-quote', apartmentId, chosen, amount],
    enabled: chosen.length > 0 && amountValid,
    retry: false,
    queryFn: () =>
      api<PaymentQuote>(`${base}/payment-orders/quote`, {
        method: 'POST',
        body: JSON.stringify({ invoiceIds: chosen, amount: amount === '' ? null : amount }),
      }),
  });

  const create = useMutation({
    mutationFn: () =>
      api<PaymentOrder>(`${base}/payment-orders`, {
        method: 'POST',
        headers: { 'Idempotency-Key': key() },
        body: JSON.stringify({ flatId, invoiceIds: chosen, amount: quote.data!.amount }),
      }),
    onSuccess: (order) => {
      renewKey();
      const orderPage = `/s/${apartmentId}/resident/pay/orders/${order.orderId}`;
      const c = order.checkout;
      if (c?.provider === 'MOCK') {
        navigate(`/s/${apartmentId}/resident/pay/checkout/${c.checkoutRef}?order=${order.orderId}`);
      } else if (c?.provider === 'RAZORPAY') {
        openRazorpayCheckout({ keyId: c.keyId, checkoutRef: c.checkoutRef, amountPaise: c.amountPaise, currency: c.currency, name: c.name },
          async (ret) => {
            if (ret) {
              // The server verifies the signature and fetches the payment from Razorpay; this never marks it paid by itself.
              await api(`${base}/payment-orders/${order.orderId}/checkout-return`, { method: 'POST', body: JSON.stringify(ret) })
                .catch(() => undefined);
            }
            navigate(orderPage);
          }).catch(() => navigate(orderPage));
      } else {
        navigate(orderPage);
      }
    },
  });

  if (!membership) return null;
  const toggle = (id: string) => setSelected(chosen.includes(id) ? chosen.filter((x) => x !== id) : [...chosen, id]);
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (quote.data && chosen.length > 0) create.mutate();
  };

  return (
    <section>
      <h1>{t('pay.title')}</h1>
      {availability.data && !availability.data.onlinePaymentsEnabled && (
        <div className="alert alert-info"><p>{t('resident.onlineUnavailable')}</p></div>
      )}
      {flats.length > 1 && (
        <SelectField label={t('pay.flat')} value={flatId} onChange={(e) => setParams({ flat: e.target.value })}>
          {flats.map((f) => <option key={f.flatId} value={f.flatId}>{f.label}</option>)}
        </SelectField>
      )}
      {invoices.isLoading && <Loading />}
      <ErrorMessage error={invoices.error} onRetry={() => invoices.refetch()} />
      {invoices.data && open.length === 0 && <Empty>{t('pay.noDues')}</Empty>}
      {open.length > 0 && availability.data?.onlinePaymentsEnabled && (
        <form onSubmit={submit} noValidate>
          <fieldset className="panel">
            <legend>{t('pay.selectInvoices')}</legend>
            <ul className="check-list">
              {open.map((inv) => (
                <li key={inv.id}>
                  <label className="check">
                    <input type="checkbox" checked={chosen.includes(inv.id)} onChange={() => toggle(inv.id)} />
                    <span>
                      <strong>{inv.number}</strong> · {t(`invoices.types.${inv.type}`)} · {formatPeriod(inv.period, i18n.language)}
                      <span className="hint"> {t('invoices.dueDate')}: {formatDate(inv.dueDate, i18n.language)}</span>
                    </span>
                    <Money value={inv.outstanding} />
                  </label>
                </li>
              ))}
            </ul>
            {chosen.length === 0 && <p className="field-error" role="alert">{t('pay.selectAtLeastOne')}</p>}
          </fieldset>

          {quote.data && (
            <dl className="kv">
              <dt>{t('pay.payable')}</dt>
              <dd><Money value={quote.data.payable} strong /></dd>
            </dl>
          )}
          <Field label={t('pay.amount')} inputMode="decimal" value={amount} placeholder={quote.data?.payable}
                 hint={t('pay.amountHint')} error={amountValid ? undefined : t('payments.amountInvalid')}
                 onChange={(e) => setAmount(e.target.value.trim())} />
          <ErrorMessage error={quote.error} />

          {quote.data && quote.data.allocations.length > 0 && (
            <div className="panel">
              <h2>{t('pay.allocation')}</h2>
              <ul className="alloc-list">
                {quote.data.allocations.map((a) => (
                  <li key={a.invoiceId}><span>{a.number}</span> <Money value={a.amount} /></li>
                ))}
              </ul>
            </div>
          )}
          <p className="hint">{t('pay.secureNote')}</p>
          <ErrorMessage error={create.error} />
          <div className="actions">
            <button className="btn btn-primary" disabled={!quote.data || chosen.length === 0 || !amountValid || create.isPending}>
              {t('pay.continue')} {quote.data && <Money value={quote.data.amount} />}
            </button>
            <Link className="btn btn-secondary" to={`/s/${apartmentId}/resident/home`}>{t('app.cancel')}</Link>
          </div>
        </form>
      )}
    </section>
  );
}
