import { useNavigate, useParams, useSearchParams } from 'react-router';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import type { MockCheckout } from '../../api/types';
import { ErrorMessage, Loading } from '../../components/common';
import { Money, useApiBase } from '../billing/shared';

/**
 * Stand-in for a provider's hosted checkout page, available only with the mock gateway (dev/test).
 * Its buttons make the mock gateway send a signed webhook; this page never marks anything paid. It
 * then returns to the order page, which shows only what the server has verified.
 */
export function MockCheckoutPage() {
  const { t } = useTranslation();
  const { apartmentId, checkoutRef } = useParams();
  const [params] = useSearchParams();
  const orderId = params.get('order');
  const navigate = useNavigate();
  const base = useApiBase();
  const info = useQuery({
    queryKey: ['mock-checkout', checkoutRef],
    queryFn: () => api<MockCheckout>(`${base}/mock-gateway/checkout/${checkoutRef}`),
  });
  const complete = useMutation({
    mutationFn: (outcome: 'SUCCESS' | 'FAILURE') =>
      api(`${base}/mock-gateway/checkout/${checkoutRef}/complete`, { method: 'POST', body: JSON.stringify({ outcome }) }),
    onSettled: () => {
      if (orderId) navigate(`/s/${apartmentId}/resident/pay/orders/${orderId}`, { replace: true });
    },
  });

  return (
    <section className="checkout">
      <div className="alert alert-warn" role="note"><p><strong>{t('checkout.mockBanner')}</strong></p></div>
      <h1>{t('checkout.title')}</h1>
      {info.isLoading && <Loading />}
      <ErrorMessage error={info.error} />
      {info.data && (info.data.expired ? (
        <p className="alert alert-error">{t('checkout.expired')}</p>
      ) : (
        <>
          <dl className="kv">
            <dt>{t('checkout.amount')}</dt>
            <dd><Money value={info.data.amount} strong /></dd>
          </dl>
          <ErrorMessage error={complete.error} />
          <div className="actions">
            <button type="button" className="btn btn-primary" disabled={complete.isPending} onClick={() => complete.mutate('SUCCESS')}>
              {t('checkout.paySuccess')}
            </button>
            <button type="button" className="btn btn-secondary" disabled={complete.isPending} onClick={() => complete.mutate('FAILURE')}>
              {t('checkout.payFail')}
            </button>
          </div>
        </>
      ))}
    </section>
  );
}
