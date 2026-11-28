import { useState, type FormEvent } from 'react';
import { useParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import type { Notice, NotificationJob } from '../../api/types';
import { Empty, ErrorMessage, Field, Loading } from '../../components/common';
import { isStaff, useMembership } from '../../components/Layout';
import { formatDate } from '../../lib/format';
import { StatusBadge, useApiBase } from '../billing/shared';

/** Shows the Telugu version when the user reads Telugu and one exists; otherwise English, clearly marked. */
export function NoticeCard({ notice }: { notice: Notice }) {
  const { t, i18n } = useTranslation();
  const te = i18n.language === 'te-IN';
  const useTe = te && notice.hasTelugu;
  return (
    <article className="card" lang={useTe ? 'te-IN' : 'en-IN'}>
      <div className="card-head">
        <h3>{useTe ? notice.titleTe : notice.titleEn}</h3>
        {notice.publishAt && <span className="hint">{formatDate(notice.publishAt, i18n.language)}</span>}
      </div>
      {te && !notice.hasTelugu && <p className="badge badge-muted">{t('notices.englishOnly')}</p>}
      <p className="notice-body">{useTe ? notice.bodyTe : notice.bodyEn}</p>
    </article>
  );
}

/** Published notices (resident home and notices page). */
export function PublishedNotices({ limit }: { limit?: number }) {
  const { t } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const q = useQuery({ queryKey: ['notices', apartmentId, 'published'], queryFn: () => api<Notice[]>(`${base}/notices`) });
  const items = (q.data ?? []).slice(0, limit ?? 50);
  return (
    <>
      {q.isLoading && <Loading />}
      <ErrorMessage error={q.error} onRetry={() => q.refetch()} />
      {q.data && items.length === 0 && <Empty>{t('notices.none')}</Empty>}
      {items.length > 0 && <div className="card-list">{items.map((n) => <NoticeCard key={n.id} notice={n} />)}</div>}
    </>
  );
}

/** Supporting screen: notices for everyone; drafting, publishing and the delivery log for staff. */
export function NoticesPage() {
  const { t } = useTranslation();
  const membership = useMembership();
  const staff = isStaff(membership);
  return (
    <section>
      <h1>{t('notices.title')}</h1>
      {staff ? <ManageNotices /> : <PublishedNotices />}
      {staff && <DeliveryLog />}
    </section>
  );
}

function ManageNotices() {
  const { t, i18n } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const qc = useQueryClient();
  const q = useQuery({ queryKey: ['notices', apartmentId, 'all'], queryFn: () => api<Notice[]>(`${base}/notices?all=true`) });
  const [form, setForm] = useState({ titleEn: '', bodyEn: '', titleTe: '', bodyTe: '' });
  const [email, setEmail] = useState(false);
  const refresh = () => void qc.invalidateQueries({ queryKey: ['notices', apartmentId] });
  const create = useMutation({
    mutationFn: () => api<Notice>(`${base}/notices`, { method: 'POST', body: JSON.stringify(form) }),
    onSuccess: () => { setForm({ titleEn: '', bodyEn: '', titleTe: '', bodyTe: '' }); refresh(); },
  });
  const publish = useMutation({
    mutationFn: (id: string) => api<Notice>(`${base}/notices/${id}/publish`, { method: 'POST', body: JSON.stringify({ emailResidents: email }) }),
    onSuccess: refresh,
  });
  const archive = useMutation({
    mutationFn: (id: string) => api<Notice>(`${base}/notices/${id}/archive`, { method: 'POST' }),
    onSuccess: refresh,
  });
  const teIncomplete = !form.titleTe.trim() !== !form.bodyTe.trim();

  return (
    <>
      <form className="panel" onSubmit={(e: FormEvent) => { e.preventDefault(); if (!teIncomplete) create.mutate(); }}>
        <h2>{t('notices.new')}</h2>
        <Field label={t('notices.titleEn')} value={form.titleEn} maxLength={150} required lang="en-IN"
               onChange={(e) => setForm({ ...form, titleEn: e.target.value })} />
        <div className="field">
          <label htmlFor="notice-body-en">{t('notices.bodyEn')}</label>
          <textarea id="notice-body-en" rows={4} maxLength={4000} required lang="en-IN" value={form.bodyEn}
                    onChange={(e) => setForm({ ...form, bodyEn: e.target.value })} />
        </div>
        <Field label={t('notices.titleTe')} value={form.titleTe} maxLength={150} lang="te-IN" hint={t('notices.teluguOptional')}
               onChange={(e) => setForm({ ...form, titleTe: e.target.value })} />
        <div className="field">
          <label htmlFor="notice-body-te">{t('notices.bodyTe')}</label>
          <textarea id="notice-body-te" rows={4} maxLength={4000} lang="te-IN" value={form.bodyTe}
                    onChange={(e) => setForm({ ...form, bodyTe: e.target.value })} />
        </div>
        {teIncomplete && <p className="field-error" role="alert">{t('notices.teluguPair')}</p>}
        <ErrorMessage error={create.error} />
        <button className="btn btn-primary" disabled={!form.titleEn.trim() || !form.bodyEn.trim() || teIncomplete || create.isPending}>
          {t('notices.saveDraft')}
        </button>
      </form>

      <h2>{t('notices.allNotices')}</h2>
      <label className="checkbox">
        <input type="checkbox" checked={email} onChange={(e) => setEmail(e.target.checked)} />
        <span>{t('notices.emailOnPublish')}</span>
      </label>
      <ErrorMessage error={publish.error ?? archive.error} />
      {q.isLoading && <Loading />}
      {q.data && q.data.length === 0 && <Empty>{t('notices.none')}</Empty>}
      <ul className="card-list">
        {(q.data ?? []).map((n) => (
          <li key={n.id}>
            <NoticeCard notice={n} />
            <div className="actions">
              <StatusBadge status={n.status} />
              {!n.hasTelugu && <span className="hint">{t('notices.noTelugu')}</span>}
              {n.status === 'DRAFT' && (
                <button type="button" className="btn btn-primary btn-small" disabled={publish.isPending}
                        onClick={() => publish.mutate(n.id)}>{t('notices.publish')}</button>
              )}
              {n.status === 'PUBLISHED' && (
                <button type="button" className="btn btn-secondary btn-small" disabled={archive.isPending}
                        onClick={() => archive.mutate(n.id)}>{t('notices.archive')}</button>
              )}
              {n.publishAt && <span className="hint">{formatDate(n.publishAt, i18n.language)}</span>}
            </div>
          </li>
        ))}
      </ul>
    </>
  );
}

function DeliveryLog() {
  const { t, i18n } = useTranslation();
  const { apartmentId } = useParams();
  const base = useApiBase();
  const q = useQuery({ queryKey: ['notifications', apartmentId], queryFn: () => api<NotificationJob[]>(`${base}/notifications?limit=50`) });
  return (
    <div className="panel">
      <h2>{t('notices.deliveryLog')}</h2>
      <p className="hint">{t('notices.deliveryHint')}</p>
      <ErrorMessage error={q.error} />
      {q.data && q.data.length === 0 && <Empty />}
      {q.data && q.data.length > 0 && (
        <div className="table-wrap" tabIndex={0}>
          <table>
            <thead>
              <tr>
                <th scope="col">{t('notices.when')}</th>
                <th scope="col">{t('notices.kind')}</th>
                <th scope="col">{t('notices.recipient')}</th>
                <th scope="col">{t('dues.flat')}</th>
                <th scope="col">{t('payments.status')}</th>
                <th scope="col">{t('recon.lastError')}</th>
              </tr>
            </thead>
            <tbody>
              {q.data.map((j) => (
                <tr key={j.id}>
                  <td>{formatDate(j.createdAt, i18n.language)}</td>
                  <td>{t(`notices.templates.${j.template}`)}</td>
                  <td>{j.recipientName}</td>
                  <td>{j.flatLabel ?? '—'}</td>
                  <td><StatusBadge status={j.status} /></td>
                  <td>{j.lastError ? t(`notices.reasons.${j.lastError}`, { defaultValue: j.lastError }) : '—'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}
