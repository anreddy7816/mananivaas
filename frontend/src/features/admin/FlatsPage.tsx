import { useState, type FormEvent } from 'react';
import { useParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import type { Block, Flat, Page } from '../../api/types';
import { Empty, ErrorMessage, Field, Loading, Pager, SelectField } from '../../components/common';
import { isAdmin, useMembership } from '../../components/Layout';

export function FlatsPage() {
  const { t } = useTranslation();
  const { apartmentId } = useParams();
  const membership = useMembership();
  const qc = useQueryClient();
  const [q, setQ] = useState('');
  const [page, setPage] = useState(0);
  const base = `/api/v1/apartments/${apartmentId}`;

  const flats = useQuery({
    queryKey: ['flats', apartmentId, q, page],
    queryFn: () => api<Page<Flat>>(`${base}/flats?page=${page}&size=20${q ? `&q=${encodeURIComponent(q)}` : ''}`),
  });
  const blocks = useQuery({ queryKey: ['blocks', apartmentId], queryFn: () => api<Block[]>(`${base}/blocks`) });

  const [newBlock, setNewBlock] = useState('');
  const [newFlat, setNewFlat] = useState({ blockId: '', flatCode: '', areaSqft: '' });
  const createBlock = useMutation({
    mutationFn: () => api(`${base}/blocks`, { method: 'POST', body: JSON.stringify({ code: newBlock }) }),
    onSuccess: () => {
      setNewBlock('');
      void qc.invalidateQueries({ queryKey: ['blocks', apartmentId] });
    },
  });
  const createFlat = useMutation({
    mutationFn: () =>
      api(`${base}/flats`, {
        method: 'POST',
        body: JSON.stringify({
          blockId: newFlat.blockId || null,
          flatCode: newFlat.flatCode,
          areaSqft: newFlat.areaSqft || null,
        }),
      }),
    onSuccess: () => {
      setNewFlat({ blockId: newFlat.blockId, flatCode: '', areaSqft: '' });
      void qc.invalidateQueries({ queryKey: ['flats', apartmentId] });
    },
  });

  return (
    <section>
      <h1>{t('flats.title')}</h1>
      <form className="toolbar" role="search" onSubmit={(e) => e.preventDefault()}>
        <Field label={t('app.search')} placeholder={t('flats.searchPlaceholder')} value={q}
               onChange={(e) => { setQ(e.target.value); setPage(0); }} />
      </form>

      {flats.isLoading && <Loading />}
      <ErrorMessage error={flats.error} onRetry={() => flats.refetch()} />
      {flats.data && flats.data.items.length === 0 && <Empty />}
      {flats.data && flats.data.items.length > 0 && (
        <div className="table-wrap" tabIndex={0}>
          <table>
            <thead>
              <tr>
                <th scope="col">{t('flats.code')}</th>
                <th scope="col">{t('flats.area')}</th>
                <th scope="col">{t('flats.status')}</th>
              </tr>
            </thead>
            <tbody>
              {flats.data.items.map((f) => (
                <tr key={f.id}>
                  <td>{f.label}</td>
                  <td className="num">{f.areaSqft ?? '—'}</td>
                  <td>{f.active ? t('flats.active') : t('flats.inactive')}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <Pager page={flats.data.page} totalPages={flats.data.totalPages} onPage={setPage} />
        </div>
      )}

      {isAdmin(membership) && (
        <div className="grid-2">
          <form className="panel" onSubmit={(e: FormEvent) => { e.preventDefault(); createBlock.mutate(); }}>
            <h2>{t('flats.addBlock')}</h2>
            <ErrorMessage error={createBlock.error} />
            <Field label={t('flats.blockCode')} value={newBlock} onChange={(e) => setNewBlock(e.target.value)} maxLength={20} />
            <button className="btn btn-primary" disabled={!newBlock.trim() || createBlock.isPending}>{t('app.save')}</button>
          </form>
          <form className="panel" onSubmit={(e: FormEvent) => { e.preventDefault(); createFlat.mutate(); }}>
            <h2>{t('flats.add')}</h2>
            <ErrorMessage error={createFlat.error} />
            <SelectField label={t('flats.block')} value={newFlat.blockId} onChange={(e) => setNewFlat({ ...newFlat, blockId: e.target.value })}>
              <option value="">{t('flats.noBlock')}</option>
              {blocks.data?.map((b) => <option key={b.id} value={b.id}>{b.code}</option>)}
            </SelectField>
            <Field label={t('flats.flatCode')} value={newFlat.flatCode} maxLength={20}
                   onChange={(e) => setNewFlat({ ...newFlat, flatCode: e.target.value })} />
            <Field label={t('flats.area')} value={newFlat.areaSqft} inputMode="decimal"
                   onChange={(e) => setNewFlat({ ...newFlat, areaSqft: e.target.value })} />
            <button className="btn btn-primary" disabled={!newFlat.flatCode.trim() || createFlat.isPending}>{t('app.save')}</button>
          </form>
        </div>
      )}
    </section>
  );
}
