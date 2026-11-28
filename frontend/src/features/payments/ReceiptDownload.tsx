import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { download } from '../../api/client';
import { ErrorMessage } from '../../components/common';
import { useApiBase } from '../billing/shared';

/** Downloads the receipt PDF in the user's current language (bearer token in a header, never in the URL). */
export function ReceiptDownload({ receiptId, receiptNo }: { receiptId: string; receiptNo: string }) {
  const { t, i18n } = useTranslation();
  const base = useApiBase();
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  const locale = i18n.language === 'te-IN' ? 'te-IN' : 'en-IN';
  return (
    <>
      <button
        type="button"
        className="btn btn-secondary btn-small"
        disabled={busy}
        onClick={async () => {
          setBusy(true);
          setError(null);
          try {
            await download(`${base}/receipts/${receiptId}/pdf?locale=${locale}`, `${receiptNo}-${locale}.pdf`);
          } catch (e) {
            setError(e);
          } finally {
            setBusy(false);
          }
        }}
      >
        {t('payments.downloadReceipt', { number: receiptNo })}
      </button>
      <ErrorMessage error={error} />
    </>
  );
}
