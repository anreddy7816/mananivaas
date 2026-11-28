import { useState, type FormEvent } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import type { Page, PlatformApartment } from '../../api/types';
import { Empty, ErrorMessage, Field, Loading, Pager } from '../../components/common';
import { GatewayLinks } from './GatewayLinks';
import { MfaReset } from './MfaReset';

export function PlatformPage() {
  const { t } = useTranslation();
  const qc = useQueryClient();
  const [page, setPage] = useState(0);
  const list = useQuery({
    queryKey: ['platform', page],
    queryFn: () => api<Page<PlatformApartment>>(`/api/v1/platform/apartments?page=${page}&size=20`),
  });
  const [form, setForm] = useState({ name: '', code: '', adminFullName: '', adminEmail: '' });
  const create = useMutation({
    mutationFn: () => api('/api/v1/platform/apartments', { method: 'POST', body: JSON.stringify(form) }),
    onSuccess: () => {
      setForm({ name: '', code: '', adminFullName: '', adminEmail: '' });
      void qc.invalidateQueries({ queryKey: ['platform'] });
    },
  });
  const setStatus = useMutation({
    mutationFn: ({ id, status, reason }: { id: string; status: string; reason: string }) =>
      api(`/api/v1/platform/apartments/${id}/status`, { method: 'PATCH', body: JSON.stringify({ status, reason }) }),
    onSuccess: () => void qc.invalidateQueries({ queryKey: ['platform'] }),
  });

  function toggle(a: PlatformApartment) {
    const reason = window.prompt(t('platform.reason'));
    if (reason && reason.trim()) {
      setStatus.mutate({ id: a.id, status: a.status === 'ACTIVE' ? 'SUSPENDED' : 'ACTIVE', reason: reason.trim() });
    }
  }

  return (
    <section>
      <h1>{t('platform.title')}</h1>
      <p className="muted">{t('platform.metadataOnly')}</p>
      {list.isLoading && <Loading />}
      <ErrorMessage error={list.error ?? setStatus.error} onRetry={() => list.refetch()} />
      {list.data?.items.length === 0 && <Empty />}
      {list.data && list.data.items.length > 0 && (
        <div className="table-wrap" tabIndex={0}>
          <table>
            <thead>
              <tr>
                <th scope="col">{t('platform.name')}</th>
                <th scope="col">{t('platform.code')}</th>
                <th scope="col">{t('platform.flatCount')}</th>
                <th scope="col">{t('platform.status')}</th>
                <th scope="col"><span className="visually-hidden">actions</span></th>
              </tr>
            </thead>
            <tbody>
              {list.data.items.map((a) => (
                <tr key={a.id}>
                  <td>{a.name}</td>
                  <td><code>{a.code}</code></td>
                  <td className="num">{a.flatCount}</td>
                  <td>{a.status}</td>
                  <td>
                    <button type="button" className="btn btn-secondary" onClick={() => toggle(a)}>
                      {a.status === 'ACTIVE' ? t('platform.suspend') : t('platform.activate')}
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          <Pager page={list.data.page} totalPages={list.data.totalPages} onPage={setPage} />
        </div>
      )}
      <form className="panel" onSubmit={(e: FormEvent) => { e.preventDefault(); create.mutate(); }}>
        <h2>{t('platform.create')}</h2>
        <ErrorMessage error={create.error} />
        <Field label={t('platform.name')} value={form.name} onChange={(e) => setForm({ ...form, name: e.target.value })} />
        <Field label={t('platform.code')} value={form.code} onChange={(e) => setForm({ ...form, code: e.target.value.toUpperCase() })} maxLength={40} />
        <Field label={t('platform.adminName')} value={form.adminFullName} onChange={(e) => setForm({ ...form, adminFullName: e.target.value })} />
        <Field label={t('platform.adminEmail')} type="email" value={form.adminEmail} onChange={(e) => setForm({ ...form, adminEmail: e.target.value })} />
        <button className="btn btn-primary" disabled={create.isPending || !form.name || !form.code || !form.adminFullName || !form.adminEmail}>
          {t('platform.create')}
        </button>
      </form>
      <GatewayLinks />
      <MfaReset />
    </section>
  );
}
