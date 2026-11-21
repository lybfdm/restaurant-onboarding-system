import { useCallback, useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { api, ApiError, CaseDetail, ChecklistItem, formatTime, STEP_LABELS } from '../api';
import { ErrorState, Loading } from '../components/States';
import { StatusBadge } from '../components/StatusBadge';
import { useOperator } from '../operator';

const SOURCE_LABELS: Record<string, string> = { account: 'restaurant account', deal: 'deal', tasks: 'tasks' };

type Outcome =
  | { kind: 'ok'; text: string }
  | { kind: 'conflict'; changedBy?: string; changedAt?: string }
  | { kind: 'claimed'; by: string }
  | { kind: 'unconfirmed' }
  | { kind: 'error'; text: string };

export function CaseDetailPage() {
  const { id = '' } = useParams();
  const { me } = useOperator();
  const [data, setData] = useState<CaseDetail | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<ApiError | null>(null);
  const [busy, setBusy] = useState<string | null>(null); // 'claim' or a step key
  const [outcome, setOutcome] = useState<Outcome | null>(null);

  const load = useCallback((keepOutcome = false) => {
    setLoading(true);
    setError(null);
    if (!keepOutcome) setOutcome(null);
    api.case(id)
      .then(setData)
      .catch((e: ApiError) => setError(e))
      .finally(() => setLoading(false));
  }, [id]);

  useEffect(() => load(), [load]);

  const fail = (e: ApiError) => {
    if (e.code === 'conflict') setOutcome({ kind: 'conflict', changedBy: e.changedBy, changedAt: e.changedAt });
    else if (e.code === 'already_claimed') setOutcome({ kind: 'claimed', by: e.owner?.name ?? 'someone else' });
    else if (e.code === 'write_unconfirmed') setOutcome({ kind: 'unconfirmed' });
    else setOutcome({ kind: 'error', text: e.message });
  };

  const claim = async () => {
    if (!data) return;
    setBusy('claim');
    setOutcome(null);
    try {
      const res = await api.claim(data.id, data.version);
      setData({ ...data, owner: res.case.owner, version: res.case.version });
      setOutcome({ kind: 'ok', text: 'You claimed this Case.' });
      load(true);
    } catch (e) {
      fail(e as ApiError);
    } finally {
      setBusy(null);
    }
  };

  const complete = async (item: ChecklistItem) => {
    if (!data || !item.task) return;
    setBusy(item.key);
    setOutcome(null);
    try {
      await api.complete(data.id, item.key, item.task.version);
      setOutcome({ kind: 'ok', text: `${STEP_LABELS[item.key] ?? item.key}: marked completed.` });
      load(true);
    } catch (e) {
      fail(e as ApiError);
    } finally {
      setBusy(null);
    }
  };

  if (loading && !data) return <div className="page"><BackLink /><Loading label="Loading the Case…" /></div>;
  if (error && !data) {
    return (
      <div className="page">
        <BackLink />
        {error.status === 404
          ? <ErrorState error={error} title="No such Case" />
          : <ErrorState error={error} onRetry={() => load()} title="Couldn’t load this Case" />}
      </div>
    );
  }
  if (!data) return null;

  const mine = !!me && data.owner.id === me.id;
  const canClaim = !!me && data.owner.isQueue;

  return (
    <div className={`page ${loading ? 'is-stale' : ''}`}>
      <BackLink />

      <header className="case-head">
        <div>
          <p className="muted small mono">Case {data.number} · {data.status}</p>
          <h1>{data.restaurantName}</h1>
          <p className="case-meta">
            <span>
              Owner:{' '}
              {data.owner.isQueue ? <span className="pill pill-unclaimed">○ Unclaimed ({data.owner.name})</span>
                : mine ? <span className="pill pill-mine">● You</span> : <strong>{data.owner.name}</strong>}
            </span>
            <span>Age: <strong>{data.ageDays} {data.ageDays === 1 ? 'day' : 'days'}</strong></span>
          </p>
        </div>
        <div className="case-actions">
          {canClaim && (
            <button onClick={claim} disabled={busy !== null}>{busy === 'claim' ? 'Claiming…' : 'Claim'}</button>
          )}
          {!me && <p className="muted small">Pick who you are to claim or complete.</p>}
          <Link className="small" to={`/activity?caseId=${encodeURIComponent(data.id)}`}>Activity for this Case</Link>
        </div>
      </header>

      <div aria-live="polite">
        {outcome && <OutcomeNotice outcome={outcome} onReload={() => load()} />}
        {error && data && <p className="notice notice-error" role="alert">Couldn’t refresh: {error.message} <button className="link" onClick={() => load(true)}>Retry</button></p>}
      </div>

      {data.unavailable.length > 0 && (
        <div className="notice notice-warn" role="alert">
          Couldn’t load the {data.unavailable.map((s) => SOURCE_LABELS[s] ?? s).join(' and ')} from the CRM.
          The items that need it show as <strong>Unknown</strong>, not as missing.{' '}
          <button onClick={() => load(true)} disabled={loading}>{loading ? 'Retrying…' : 'Retry'}</button>
        </div>
      )}

      <section aria-labelledby="checklist-title">
        <h2 id="checklist-title">Checklist</h2>
        <ol className="checklist">
          {data.checklist.map((item) => (
            <li key={item.key} className={`check check-${item.status === 'N/A' ? 'na' : item.status.toLowerCase()}`}>
              <StatusBadge status={item.status} />
              <div className="check-body">
                <p className="check-title">{STEP_LABELS[item.key] ?? item.key}</p>
                <p className="check-message">
                  {item.message}
                  {item.overdueDays ? <span className="overdue"> · {item.overdueDays} {item.overdueDays === 1 ? 'day' : 'days'} overdue</span> : null}
                </p>
              </div>
              {item.completable && (
                <button className="secondary" disabled={!me || busy !== null} onClick={() => complete(item)}
                        title={me ? '' : 'Pick who you are first'}>
                  {busy === item.key ? 'Saving…' : 'Complete'}
                </button>
              )}
            </li>
          ))}
        </ol>
      </section>
    </div>
  );
}

function OutcomeNotice({ outcome, onReload }: { outcome: Outcome; onReload: () => void }) {
  switch (outcome.kind) {
    case 'ok':
      return <p className="notice notice-ok">✓ {outcome.text}</p>;
    case 'conflict':
      return (
        <p className="notice notice-warn" role="alert">
          Not saved: this was changed by <strong>{outcome.changedBy ?? 'someone'}</strong> at {formatTime(outcome.changedAt)} since
          you loaded it. <button onClick={onReload}>Reload</button>
        </p>
      );
    case 'claimed':
      return <p className="notice notice-warn" role="alert">Not saved: {outcome.by} already owns this Case. <button onClick={onReload}>Reload</button></p>;
    case 'unconfirmed':
      return (
        <p className="notice notice-warn" role="alert">
          The CRM didn’t confirm the change: it may or may not have been saved. <button onClick={onReload}>Reload to check</button>
        </p>
      );
    case 'error':
      return <p className="notice notice-error" role="alert">Not saved: {outcome.text}</p>;
  }
}

function BackLink() {
  return <p className="back"><Link to="/">← All Cases</Link></p>;
}
