import { useState, type FormEvent } from 'react';
import { useParams } from 'react-router';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { api, download } from '../../api/client';
import type { ImportCommit, ImportPreview } from '../../api/types';
import { ErrorMessage } from '../../components/common';
import { formatInr } from '../../lib/format';

/** Upload -> preview (nothing saved) -> confirm (all-or-nothing). */
export function ImportPage() {
  const { t } = useTranslation();
  const { apartmentId } = useParams();
  const qc = useQueryClient();
  const base = `/api/v1/apartments/${apartmentId}/imports`;
  const [file, setFile] = useState<File | null>(null);
  const [preview, setPreview] = useState<ImportPreview | null>(null);
  const [result, setResult] = useState<ImportCommit | null>(null);

  const doPreview = useMutation({
    mutationFn: () => {
      const fd = new FormData();
      fd.append('file', file as File);
      return api<ImportPreview>(`${base}/preview`, { method: 'POST', body: fd });
    },
    onSuccess: (p) => {
      setPreview(p);
      setResult(null);
    },
  });
  const commit = useMutation({
    mutationFn: () => api<ImportCommit>(`${base}/${preview!.importId}/commit`, { method: 'POST' }),
    onSuccess: (r) => {
      setResult(r);
      setPreview(null);
      void qc.invalidateQueries({ queryKey: ['flats', apartmentId] });
      void qc.invalidateQueries({ queryKey: ['members', apartmentId] });
    },
  });

  return (
    <section>
      <h1>{t('import.title')}</h1>
      <p>{t('import.help')}</p>
      <p className="muted small">{t('import.columns')}</p>

      <form className="panel" onSubmit={(e: FormEvent) => { e.preventDefault(); doPreview.mutate(); }}>
        <div className="field">
          <label htmlFor="import-file">{t('import.file')}</label>
          <input id="import-file" type="file" accept=".csv,.xlsx,text/csv,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                 onChange={(e) => setFile(e.target.files?.[0] ?? null)} />
        </div>
        <ErrorMessage error={doPreview.error} />
        <button className="btn btn-primary" disabled={!file || doPreview.isPending}>{t('import.preview')}</button>
      </form>

      {result && (
        <div className="alert alert-ok" role="status">
          {t('import.committed', { flats: result.flatsCreated, members: result.membershipsInvited, balances: result.openingBalancesCreated })}
        </div>
      )}

      {preview && (
        <div className="panel" aria-live="polite">
          <dl className="stats">
            <div><dt>{t('import.rows')}</dt><dd>{preview.totalRows}</dd></div>
            <div><dt>{t('import.errorRows')}</dt><dd className={preview.errorRows ? 'bad' : ''}>{preview.errorRows}</dd></div>
            {preview.summary && (
              <>
                <div><dt>{t('import.flatsToCreate')}</dt><dd>{preview.summary.flatsToCreate}</dd></div>
                <div><dt>{t('import.blocksToCreate')}</dt><dd>{preview.summary.blocksToCreate}</dd></div>
                <div><dt>{t('import.membersToInvite')}</dt><dd>{preview.summary.membersToInvite}</dd></div>
                <div><dt>{t('import.arrears')}</dt><dd>{formatInr(preview.summary.arrearsTotal)}</dd></div>
              </>
            )}
          </dl>
          {preview.summary && Number(preview.summary.flatsWithArrears) > 0 && <p className="muted small">{t('import.arrearsNote')}</p>}

          {preview.warnings.map((w) => {
            const [key, count] = w.split(':');
            return <div key={w} className="alert alert-warn">{t(`import.warning_${key}`, { count: Number(count) })}</div>;
          })}
          {preview.fileErrors.map((fe) => (
            <div key={fe} className="alert alert-error">{t('import.fileError')}: {fe}</div>
          ))}

          {preview.errors.length > 0 && (
            <>
              <p>{t('import.fixAndRetry')}</p>
              <button type="button" className="btn btn-secondary"
                      onClick={() => download(`${base}/${preview.importId}/errors.csv`, `import-errors.csv`)}>
                {t('import.downloadErrors')}
              </button>
              <div className="table-wrap" tabIndex={0}>
                <table>
                  <thead>
                    <tr>
                      <th scope="col">{t('import.row')}</th>
                      <th scope="col">{t('import.column')}</th>
                      <th scope="col">{t('import.problem')}</th>
                      <th scope="col">{t('import.value')}</th>
                    </tr>
                  </thead>
                  <tbody>
                    {preview.errors.slice(0, 200).map((e, i) => (
                      <tr key={`${e.row}-${e.column}-${i}`}>
                        <td className="num">{e.row}</td>
                        <td>{e.column}</td>
                        <td>{e.message} <span className="muted small">({e.code})</span></td>
                        <td>{e.value ?? ''}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </>
          )}

          <ErrorMessage error={commit.error} />
          {preview.committable && preview.summary && (
            <button type="button" className="btn btn-primary" disabled={commit.isPending} onClick={() => commit.mutate()}>
              {t('import.commit', { count: preview.summary.flatsToCreate })}
            </button>
          )}
        </div>
      )}
    </section>
  );
}
