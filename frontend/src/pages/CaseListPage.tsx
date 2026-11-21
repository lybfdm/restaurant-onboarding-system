import { useCallback, useEffect, useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { api, ApiError, CaseListItem } from '../api';
import { AgentBox } from '../components/AgentBox';
import { Empty, ErrorState, Loading } from '../components/States';
import { useOperator } from '../operator';

type Sort = 'default' | 'age' | 'owner' | 'tasks';

const SORTS: Record<Sort, { label: string; cmp: (a: CaseListItem, b: CaseListItem) => number }> = {
  // Unclaimed first, then oldest first.
  default: { label: 'Unclaimed first', cmp: (a, b) => Number(b.owner.isQueue) - Number(a.owner.isQueue) || b.ageDays - a.ageDays },
  age: { label: 'Oldest first', cmp: (a, b) => b.ageDays - a.ageDays },
  owner: { label: 'Owner', cmp: (a, b) => a.owner.name.localeCompare(b.owner.name) || b.ageDays - a.ageDays },
  tasks: { label: 'Most open tasks', cmp: (a, b) => b.openTaskCount - a.openTaskCount || b.ageDays - a.ageDays },
};

export function CaseListPage() {
  const { me } = useOperator();
  const [params, setParams] = useSearchParams();
  const scope = params.get('scope') === 'mine' && me ? 'mine' : 'all';
  const query = params.get('q') ?? '';
  const sort = (params.get('sort') as Sort) in SORTS ? (params.get('sort') as Sort) : 'default';

  const [cases, setCases] = useState<CaseListItem[] | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<ApiError | null>(null);

  const load = useCallback(() => {
    setLoading(true);
    setError(null);
    api.cases(scope)
      .then(setCases)
      .catch((e: ApiError) => setError(e))
      .finally(() => setLoading(false));
  }, [scope, me?.email]);

  useEffect(load, [load]);

  const set = (key: string, value: string | null) => {
    const next = new URLSearchParams(params);
    if (value) next.set(key, value); else next.delete(key);
    setParams(next, { replace: true });
  };

  const shown = useMemo(() => {
    if (!cases) return [];
    const q = query.trim().toLowerCase();
    const digits = q.replace(/^0+/, '');
    return cases
      .filter((c) => !q || c.restaurantName.toLowerCase().includes(q) || c.number.includes(q)
        || (digits.length > 0 && c.number.replace(/^0+/, '').startsWith(digits)))
      .sort(SORTS[sort].cmp);
  }, [cases, query, sort]);

  const unclaimed = cases?.filter((c) => c.owner.isQueue).length ?? 0;

  return (
    <div className="page">
      <AgentBox onChanged={load} />

      <section aria-labelledby="cases-title">
        <div className="list-head">
          <h1 id="cases-title">Open Cases</h1>
          {cases && !loading && (
            <span className="muted small">{cases.length} open · {unclaimed} unclaimed</span>
          )}
        </div>

        <div className="toolbar">
          <div className="segmented" role="group" aria-label="Which Cases">
            <button aria-pressed={scope === 'all'} onClick={() => set('scope', null)}>All</button>
            <button aria-pressed={scope === 'mine'} disabled={!me} title={me ? '' : 'Pick who you are first'}
                    onClick={() => set('scope', 'mine')}>Mine</button>
          </div>
          <label className="search">
            <span className="sr-only">Search by restaurant or Case number</span>
            <input type="search" placeholder="Search restaurant or Case number" value={query}
                   onChange={(e) => set('q', e.target.value || null)} />
          </label>
          <label className="sort">
            <span className="muted small">Sort</span>
            <select value={sort} onChange={(e) => set('sort', e.target.value === 'default' ? null : e.target.value)}>
              {Object.entries(SORTS).map(([k, v]) => <option key={k} value={k}>{v.label}</option>)}
            </select>
          </label>
          <button className="secondary" onClick={load} disabled={loading}>Refresh</button>
        </div>

        {loading && !cases && <Loading label="Loading Cases…" />}
        {error && <ErrorState error={error} onRetry={load} title="Couldn’t load the Cases" />}
        {!error && cases && cases.length === 0 && (
          <Empty>{scope === 'mine' ? 'You have no open Cases. Claim one from “All”.' : 'There are no open Cases.'}</Empty>
        )}
        {!error && cases && cases.length > 0 && shown.length === 0 && (
          <Empty>No Case matches “{query}”. <button className="link" onClick={() => set('q', null)}>Clear search</button></Empty>
        )}

        {!error && shown.length > 0 && (
          <div className={`case-table ${loading ? 'is-stale' : ''}`} role="table" aria-label="Open Cases">
            <div className="case-row case-row-head" role="row">
              <span role="columnheader">Case</span>
              <span role="columnheader">Restaurant</span>
              <span role="columnheader">Owner</span>
              <span role="columnheader" className="num">Age</span>
              <span role="columnheader" className="num">Open tasks</span>
            </div>
            {shown.map((c) => (
              <Link key={c.id} to={`/cases/${encodeURIComponent(c.id)}`} className="case-row" role="row">
                <span role="cell" className="mono">{c.number}</span>
                <span role="cell" className="restaurant">{c.restaurantName}</span>
                <span role="cell">
                  {c.owner.isQueue
                    ? <span className="pill pill-unclaimed">○ Unclaimed</span>
                    : c.owner.id === me?.id ? <span className="pill pill-mine">● You</span> : c.owner.name}
                </span>
                <span role="cell" className="num"><span className="cell-label">Age </span>{c.ageDays} {c.ageDays === 1 ? 'day' : 'days'}</span>
                <span role="cell" className="num"><span className="cell-label">Open tasks </span>{c.openTaskCount}</span>
              </Link>
            ))}
          </div>
        )}
      </section>
    </div>
  );
}
