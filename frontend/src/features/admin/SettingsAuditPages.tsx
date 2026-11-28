import { useEffect, useState, type FormEvent } from 'react';
import { useParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api } from '../../api/client';
import type { Page, Settings } from '../../api/types';
import { useAuth } from '../../auth/AuthContext';
import { Empty, ErrorMessage, Field, Loading, Pager, SelectField } from '../../components/common';
import { isAdmin, useMembership } from '../../components/Layout';
import { LanguageSwitch } from '../../components/LanguageSwitch';
import { formatDate } from '../../lib/format';

export function SettingsPage() {
  const { t } = useTranslation();
  const { apartmentId } = useParams();
  const membership = useMembership();
  const { reloadMe } = useAuth();
  const qc = useQueryClient();
  const url = `/api/v1/apartments/${apartmentId}/settings`;
  const settings = useQuery({ queryKey: ['settings', apartmentId], queryFn: () => api<Settings>(url) });
  const [form, setForm] = useState<Settings | null>(null);
  const [saved, setSaved] = useState(false);
  useEffect(() => {
    if (settings.data) setForm(settings.data);
  }, [settings.data]);

  const save = useMutation({
    mutationFn: (s: Settings) =>
      api<Settings>(url, {
        method: 'PATCH',
        body: JSON.stringify({ name: s.name, address: s.address, defaultLocale: s.defaultLocale,
          paymentMakerChecker: s.paymentMakerChecker, expenseMakerChecker: s.expenseMakerChecker,
          remindersEnabled: s.remindersEnabled, reminderOffsets: s.reminderOffsets, version: s.version }),
      }),
    onSuccess: (s) => {
      qc.setQueryData(['settings', apartmentId], s);
      setSaved(true);
      void reloadMe();
    },
  });

  const editable = isAdmin(membership);
  return (
    <section>
      <h1>{t('settings.title')}</h1>
      <div className="panel">
        <LanguageSwitch />
      </div>
      {settings.isLoading && <Loading />}
      <ErrorMessage error={settings.error} onRetry={() => settings.refetch()} />
      {form && (
        <form className="panel" onSubmit={(e: FormEvent) => { e.preventDefault(); setSaved(false); save.mutate(form); }}>
          {saved && <div className="alert alert-ok" role="status">{t('app.saved')}</div>}
          <ErrorMessage error={save.error} />
          <Field label={t('settings.name')} value={form.name} disabled={!editable} onChange={(e) => setForm({ ...form, name: e.target.value })} />
          <Field label={t('settings.address')} value={form.address ?? ''} disabled={!editable} onChange={(e) => setForm({ ...form, address: e.target.value })} />
          <Field label={t('settings.code')} value={form.code} disabled readOnly />
          <Field label={t('settings.timezone')} value={form.timezone} disabled readOnly />
          <SelectField label={t('settings.defaultLocale')} value={form.defaultLocale} disabled={!editable}
                       onChange={(e) => setForm({ ...form, defaultLocale: e.target.value as Settings['defaultLocale'] })}>
            <option value="en-IN">{t('lang.en-IN')}</option>
            <option value="te-IN">{t('lang.te-IN')}</option>
          </SelectField>
          <label className="checkbox">
            <input type="checkbox" checked={form.paymentMakerChecker} disabled={!editable}
                   onChange={(e) => setForm({ ...form, paymentMakerChecker: e.target.checked })} />
            <span>{t('settings.paymentMakerChecker')}</span>
          </label>
          <label className="checkbox">
            <input type="checkbox" checked={form.expenseMakerChecker} disabled={!editable}
                   onChange={(e) => setForm({ ...form, expenseMakerChecker: e.target.checked })} />
            <span>{t('settings.expenseMakerChecker')}</span>
          </label>
          <label className="checkbox">
            <input type="checkbox" checked={form.remindersEnabled} disabled={!editable}
                   onChange={(e) => setForm({ ...form, remindersEnabled: e.target.checked })} />
            <span>{t('settings.remindersEnabled')}</span>
          </label>
          <Field label={t('settings.reminderOffsets')} value={form.reminderOffsets} disabled={!editable || !form.remindersEnabled}
                 hint={t('settings.reminderOffsetsHint')} pattern="^-?[0-9]{1,2}(,-?[0-9]{1,2}){0,5}$"
                 onChange={(e) => setForm({ ...form, reminderOffsets: e.target.value.replace(/\s/g, '') })} />
          {editable && <button className="btn btn-primary" disabled={save.isPending}>{t('app.save')}</button>}
        </form>
      )}
    </section>
  );
}

interface AuditEvent {
  id: string;
  actorName: string | null;
  action: string;
  entityType: string;
  occurredAt: string;
}

export function AuditPage() {
  const { t, i18n } = useTranslation();
  const { apartmentId } = useParams();
  const [page, setPage] = useState(0);
  const events = useQuery({
    queryKey: ['audit', apartmentId, page],
    queryFn: () => api<Page<AuditEvent>>(`/api/v1/apartments/${apartmentId}/audit-events?page=${page}&size=50`),
  });
  return (
    <section>
      <h1>{t('audit.title')}</h1>
      {events.isLoading && <Loading />}
      <ErrorMessage error={events.error} onRetry={() => events.refetch()} />
      {events.data?.items.length === 0 && <Empty />}
      {events.data && events.data.items.length > 0 && (
        <div className="table-wrap" tabIndex={0}>
          <table>
            <thead>
              <tr>
                <th scope="col">{t('audit.when')}</th>
                <th scope="col">{t('audit.who')}</th>
                <th scope="col">{t('audit.action')}</th>
                <th scope="col">{t('audit.entity')}</th>
              </tr>
            </thead>
            <tbody>
              {events.data.items.map((e) => (
                <tr key={e.id}>
                  <td>{formatDate(e.occurredAt, i18n.language)}</td>
                  <td>{e.actorName ?? '—'}</td>
                  <td><code>{e.action}</code></td>
                  <td>{e.entityType}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <Pager page={events.data.page} totalPages={events.data.totalPages} onPage={setPage} />
        </div>
      )}
    </section>
  );
}
