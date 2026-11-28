import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import { Empty, ErrorMessage, Field, Loading } from '../../components/common';
import { formatDate } from '../../lib/format';
import { StatusBadge } from '../billing/shared';

interface Link {
  id: string;
  apartmentId: string;
  apartmentName: string;
  provider: string;
  merchantRef: string;
  status: string;
  createdAt: string;
  verifiedAt: string | null;
}

/**
 * Platform operator: payment provider links (metadata only). A real provider link is activated only after
 * confirming the society's own KYC and direct settlement to its own bank account (spec §7).
 */
export function GatewayLinks() {
  const { t, i18n } = useTranslation();
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['platform-gateways'], queryFn: () => api<Link[]>('/api/v1/platform/gateway-accounts') });
  return (
    <div className="panel">
      <h2>{t('platformGateway.title')}</h2>
      <p className="hint">{t('platformGateway.help')}</p>
      {q.isLoading && <Loading />}
      <ErrorMessage error={q.error} />
      {q.data && q.data.length === 0 && <Empty />}
      <ul className="card-list">
        {(q.data ?? []).map((l) => (
          <li key={l.id} className="card">
            <div className="card-head">
              <strong>{l.apartmentName}</strong>
              <StatusBadge status={l.status} />
            </div>
            <p>{l.provider} · {l.merchantRef} · {formatDate(l.createdAt, i18n.language)}</p>
            {l.status === 'PENDING_VERIFICATION' && (
              <ActivateForm link={l} onDone={() => void qc.invalidateQueries({ queryKey: ['platform-gateways'] })} />
            )}
          </li>
        ))}
      </ul>
    </div>
  );
}

function ActivateForm({ link, onDone }: { link: Link; onDone: () => void }) {
  const { t } = useTranslation();
  const [kyc, setKyc] = useState(false);
  const [direct, setDirect] = useState(false);
  const [note, setNote] = useState('');
  const activate = useMutation({
    mutationFn: () => api(`/api/v1/platform/gateway-accounts/${link.apartmentId}/${link.id}/activate`, {
      method: 'POST', body: JSON.stringify({ kycVerified: kyc, directSettlementVerified: direct, note: note.trim() }),
    }),
    onSuccess: onDone,
  });
  return (
    <form onSubmit={(e) => { e.preventDefault(); activate.mutate(); }}>
      <label className="checkbox">
        <input type="checkbox" checked={kyc} onChange={(e) => setKyc(e.target.checked)} />
        <span>{t('platformGateway.kyc')}</span>
      </label>
      <label className="checkbox">
        <input type="checkbox" checked={direct} onChange={(e) => setDirect(e.target.checked)} />
        <span>{t('platformGateway.direct')}</span>
      </label>
      <Field label={t('platformGateway.note')} value={note} maxLength={500} required onChange={(e) => setNote(e.target.value)} />
      <ErrorMessage error={activate.error} />
      <button className="btn btn-primary btn-small" disabled={!kyc || !direct || !note.trim() || activate.isPending}>
        {t('platformGateway.activate')}
      </button>
    </form>
  );
}
