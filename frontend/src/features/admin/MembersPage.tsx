import { useState, type FormEvent } from 'react';
import { useParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import type { Member, Page, Role } from '../../api/types';
import { Empty, ErrorMessage, Field, Loading, Pager, SelectField } from '../../components/common';
import { isAdmin, useMembership } from '../../components/Layout';

export function MembersPage() {
  const { t } = useTranslation();
  const { apartmentId } = useParams();
  const membership = useMembership();
  const admin = isAdmin(membership);
  const qc = useQueryClient();
  const [page, setPage] = useState(0);
  const [q, setQ] = useState('');
  const base = `/api/v1/apartments/${apartmentId}`;

  const members = useQuery({
    queryKey: ['members', apartmentId, page, q],
    queryFn: () => api<Page<Member>>(`${base}/members?page=${page}&size=20${q ? `&q=${encodeURIComponent(q)}` : ''}`),
  });
  const refresh = () => qc.invalidateQueries({ queryKey: ['members', apartmentId] });

  const [form, setForm] = useState({ fullName: '', email: '', mobile: '', role: 'RESIDENT' as Role });
  const [notice, setNotice] = useState<string | null>(null);
  const invite = useMutation({
    mutationFn: () =>
      api(`${base}/members`, {
        method: 'POST',
        body: JSON.stringify({ ...form, email: form.email || null, mobile: form.mobile || null }),
      }),
    onSuccess: () => {
      setForm({ fullName: '', email: '', mobile: '', role: 'RESIDENT' });
      setNotice(t('members.inviteSent'));
      void refresh();
    },
  });
  const resend = useMutation({
    mutationFn: (id: string) => api(`${base}/members/${id}/invitations`, { method: 'POST' }),
    onSuccess: () => void refresh(),
  });
  const revoke = useMutation({
    mutationFn: (m: Member) =>
      api(`${base}/members/${m.id}`, { method: 'PATCH', body: JSON.stringify({ status: 'REVOKED', version: m.version }) }),
    onSuccess: () => void refresh(),
  });

  return (
    <section>
      <h1>{t('members.title')}</h1>
      <form className="toolbar" role="search" onSubmit={(e) => e.preventDefault()}>
        <Field label={t('app.search')} value={q} onChange={(e) => { setQ(e.target.value); setPage(0); }} />
      </form>
      {members.isLoading && <Loading />}
      <ErrorMessage error={members.error ?? resend.error ?? revoke.error} onRetry={() => members.refetch()} />
      {members.data?.items.length === 0 && <Empty />}
      {members.data && members.data.items.length > 0 && (
        <div className="table-wrap" tabIndex={0}>
          <table>
            <thead>
              <tr>
                <th scope="col">{t('members.name')}</th>
                <th scope="col">{t('members.role')}</th>
                <th scope="col">{t('members.flats')}</th>
                <th scope="col">{t('members.status')}</th>
                {admin && <th scope="col"><span className="visually-hidden">actions</span></th>}
              </tr>
            </thead>
            <tbody>
              {members.data.items.map((m) => (
                <tr key={m.id}>
                  <td>
                    {m.fullName}
                    <div className="muted small">{m.email ?? m.mobile}</div>
                  </td>
                  <td>{t(`role.${m.role}`)}</td>
                  <td>{m.flats.map((f) => f.flatLabel).join(', ') || '—'}</td>
                  <td>
                    {t(`members.status_${m.status}`)}
                    {m.status === 'INVITED' && m.invitation && (
                      <div className="muted small">{t(`members.delivery_${m.invitation.deliveryStatus}`)}</div>
                    )}
                  </td>
                  {admin && (
                    <td className="actions">
                      {m.status === 'INVITED' && (
                        <button type="button" className="btn btn-secondary" onClick={() => resend.mutate(m.id)}>{t('members.resend')}</button>
                      )}
                      {m.status !== 'REVOKED' && (
                        <button type="button" className="btn btn-danger"
                                onClick={() => window.confirm(t('members.revokeConfirm')) && revoke.mutate(m)}>
                          {t('members.revoke')}
                        </button>
                      )}
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
          <Pager page={members.data.page} totalPages={members.data.totalPages} onPage={setPage} />
        </div>
      )}

      {admin && (
        <form className="panel" onSubmit={(e: FormEvent) => { e.preventDefault(); setNotice(null); invite.mutate(); }}>
          <h2>{t('members.invite')}</h2>
          {notice && <div className="alert alert-ok" role="status">{notice}</div>}
          <ErrorMessage error={invite.error} />
          <Field label={t('members.name')} value={form.fullName} onChange={(e) => setForm({ ...form, fullName: e.target.value })} required maxLength={200} />
          <Field label={t('members.email')} type="email" value={form.email} hint={t('members.identifierHelp')}
                 onChange={(e) => setForm({ ...form, email: e.target.value })} />
          <Field label={t('members.mobile')} type="tel" inputMode="tel" value={form.mobile} onChange={(e) => setForm({ ...form, mobile: e.target.value })} />
          <SelectField label={t('members.role')} value={form.role} onChange={(e) => setForm({ ...form, role: e.target.value as Role })}>
            {(['RESIDENT', 'TREASURER', 'APARTMENT_ADMIN'] as Role[]).map((r) => <option key={r} value={r}>{t(`role.${r}`)}</option>)}
          </SelectField>
          <button className="btn btn-primary" disabled={!form.fullName.trim() || (!form.email && !form.mobile) || invite.isPending}>
            {t('members.invite')}
          </button>
        </form>
      )}
    </section>
  );
}
