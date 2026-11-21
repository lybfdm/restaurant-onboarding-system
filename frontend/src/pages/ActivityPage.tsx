import { useCallback, useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { ActivityRow, api, ApiError, formatTime } from '../api';
import { Empty, ErrorState, Loading } from '../components/States';

const SIZE = 25;

function describe(v: Record<string, unknown> | null): string {
  if (!v) return '—';
  return Object.entries(v).filter(([k]) => k !== 'taskId').map(([k, val]) => `${k}: ${val ?? '—'}`).join(', ');
}

export function ActivityPage() {
  const [params, setParams] = useSearchParams();
  const caseId = params.get('caseId');
  const page = Math.max(1, Number(params.get('page') ?? 1) || 1);
  const [rows, setRows] = useState<ActivityRow[] | null>(null);
  const [total, setTotal] = useState(0);
  const [error, setError] = useState<ApiError | null>(null);
  const [loading, setLoading] = useState(true);

  const load = useCallback(() => {
    setLoading(true);
    setError(null);
    api.activity(caseId, page, SIZE)
      .then((r) => { setRows(r.rows); setTotal(r.total); })
      .catch((e: ApiError) => setError(e))
      .finally(() => setLoading(false));
  }, [caseId, page]);

  useEffect(load, [load]);

  const go = (p: number) => {
    const next = new URLSearchParams(params);
    next.set('page', String(p));
    setParams(next);
  };
  const pages = Math.max(1, Math.ceil(total / SIZE));

  return (
    <div className="page">
      <p className="back"><Link to={caseId ? `/cases/${encodeURIComponent(caseId)}` : '/'}>← {caseId ? 'Back to the Case' : 'All Cases'}</Link></p>
      <div className="list-head">
        <h1>Activity{caseId ? ` for ${caseId}` : ''}</h1>
        <span className="muted small">Every change attempted from Onboarding Desk, newest first</span>
      </div>
      {caseId && <p><button className="link" onClick={() => setParams({})}>Show all Cases</button></p>}

      {loading && !rows && <Loading />}
      {error && <ErrorState error={error} onRetry={load} />}
      {!error && rows && rows.length === 0 && <Empty>No changes yet.</Empty>}
      {!error && rows && rows.length > 0 && (
        <div className={`activity ${loading ? 'is-stale' : ''}`}>
          {rows.map((r) => (
            <div key={r.id} className={`activity-row activity-${r.result}`}>
              <span className="activity-result">{r.result === 'success' ? '✓ Done' : `✕ Failed${r.error ? ` (${r.error})` : ''}`}</span>
              <span className="activity-what"><strong>{r.action}</strong> on <Link to={`/cases/${encodeURIComponent(r.caseId)}`}>{r.caseId}</Link></span>
              <span className="activity-change muted">{describe(r.before)} → {describe(r.after)}</span>
              <span className="activity-who small">{r.operator} · {formatTime(r.at)}</span>
            </div>
          ))}
        </div>
      )}
      {pages > 1 && (
        <div className="pager">
          <button className="secondary" disabled={page <= 1} onClick={() => go(page - 1)}>Newer</button>
          <span className="muted small">Page {page} of {pages}</span>
          <button className="secondary" disabled={page >= pages} onClick={() => go(page + 1)}>Older</button>
        </div>
      )}
    </div>
  );
}
