import { FormEvent, KeyboardEvent, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { AgentReply, api, ApiError, formatTime, Proposal } from '../api';
import { useOperator } from '../operator';

type Turn = { role: 'user' | 'assistant'; text: string };
type ProposalState =
  | { kind: 'pending'; proposal: Proposal }
  | { kind: 'confirming'; proposal: Proposal }
  | { kind: 'done'; proposal: Proposal; message: string }
  | { kind: 'canceled'; proposal: Proposal }
  | { kind: 'failed'; proposal: Proposal; error: ApiError };

const EXAMPLES = [
  'Which unclaimed Case is the oldest?',
  'What is blocking 00100442?',
  'Claim the oldest unclaimed Case.',
];

/**
 * The agent's box. The agent only proposes; the write happens when the person presses Confirm, and the server
 * checks the proposal (who, which record, which version) on its own.
 */
export function AgentBox({ onChanged }: { onChanged: () => void }) {
  const { me } = useOperator();
  const [available, setAvailable] = useState<boolean | null>(null);
  const [text, setText] = useState('');
  const [turns, setTurns] = useState<Turn[]>([]);
  const [working, setWorking] = useState(false);
  const [error, setError] = useState<ApiError | null>(null);
  const [last, setLast] = useState<AgentReply | null>(null);
  const [proposal, setProposal] = useState<ProposalState | null>(null);
  const input = useRef<HTMLTextAreaElement>(null);

  useEffect(() => {
    api.agentStatus().then((s) => setAvailable(s.available)).catch(() => setAvailable(false));
  }, []);

  const ask = async (message: string) => {
    if (!message.trim() || working) return;
    setWorking(true);
    setError(null);
    setLast(null);
    if (proposal?.kind === 'pending') setProposal(null);
    try {
      const reply = await api.ask(message, turns.slice(-8));
      setLast(reply);
      setTurns((t) => [...t, { role: 'user' as const, text: message }, { role: 'assistant' as const, text: reply.reply }].slice(-12));
      setProposal(reply.proposal ? { kind: 'pending', proposal: reply.proposal } : null);
      setText('');
    } catch (e) {
      const err = e as ApiError;
      if (err.code === 'agent_unavailable') setAvailable(false);
      setError(err);
    } finally {
      setWorking(false);
      input.current?.focus();
    }
  };

  const submit = (e: FormEvent) => {
    e.preventDefault();
    void ask(text);
  };

  const onKey = (e: KeyboardEvent<HTMLTextAreaElement>) => {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault();
      void ask(text);
    }
  };

  const confirm = async (p: Proposal) => {
    setProposal({ kind: 'confirming', proposal: p });
    try {
      const done = await api.confirm(p.id);
      setProposal({ kind: 'done', proposal: p, message: done.message });
      onChanged();
    } catch (e) {
      setProposal({ kind: 'failed', proposal: p, error: e as ApiError });
      onChanged();
    }
  };

  const cancel = async (p: Proposal) => {
    setProposal({ kind: 'canceled', proposal: p });
    try { await api.cancel(p.id); } catch { /* already gone: nothing to undo */ }
  };

  const disabled = !me || available === false;

  return (
    <section className="agent" aria-labelledby="agent-title">
      <div className="agent-head">
        <h2 id="agent-title">Ask the desk</h2>
        {available === false && <span className="pill pill-muted">Agent unavailable</span>}
      </div>

      {available === false && (
        <p className="muted small">
          The agent isn’t available right now (no model is configured or the model can’t be reached).
          Everything else on this page works.
        </p>
      )}
      {available !== false && !me && <p className="muted small">Pick who you are (top right) to use the agent.</p>}

      <form onSubmit={submit} className="agent-form">
        <label htmlFor="agent-input" className="sr-only">Request for the agent</label>
        <textarea
          id="agent-input"
          ref={input}
          rows={2}
          maxLength={2000}
          value={text}
          disabled={disabled || working}
          placeholder={disabled ? '' : 'e.g. “What is blocking 00100442?”'}
          onChange={(e) => setText(e.target.value)}
          onKeyDown={onKey}
        />
        <button type="submit" disabled={disabled || working || !text.trim()}>
          {working ? 'Working…' : 'Ask'}
        </button>
      </form>

      {!disabled && turns.length === 0 && !working && (
        <div className="examples">
          {EXAMPLES.map((ex) => (
            <button key={ex} type="button" className="chip" onClick={() => void ask(ex)}>{ex}</button>
          ))}
        </div>
      )}

      <div aria-live="polite">
        {working && <p className="agent-working"><span className="spinner" aria-hidden="true" /> The agent is working…</p>}
        {error && (
          <p className="notice notice-error" role="alert">
            {error.code === 'agent_unavailable' ? 'The agent is unavailable. ' : ''}{error.message}
          </p>
        )}
        {last && (
          <div className="agent-answer">
            <p className="agent-question">{turns[turns.length - 2]?.text}</p>
            <p className="agent-reply">{last.reply}</p>
            <p className="muted tiny">
              {last.usage.modelCalls} model {last.usage.modelCalls === 1 ? 'step' : 'steps'} · {last.usage.crmCalls} CRM calls
              {last.limitReached ? ' · stopped at the limit' : ''}
            </p>
          </div>
        )}
        {proposal && <ProposalCard state={proposal} onConfirm={confirm} onCancel={cancel} />}
      </div>

      {turns.length > 0 && !working && (
        <button type="button" className="link small" onClick={() => { setTurns([]); setLast(null); setProposal(null); setError(null); }}>
          Start over
        </button>
      )}
    </section>
  );
}

function ProposalCard({ state, onConfirm, onCancel }: {
  state: ProposalState; onConfirm: (p: Proposal) => void; onCancel: (p: Proposal) => void;
}) {
  const p = state.proposal;
  return (
    <div className={`proposal proposal-${state.kind}`}>
      <p className="proposal-label">Proposed action</p>
      <p className="proposal-summary">{p.summary}</p>
      <p className="tiny muted">
        <Link to={`/cases/${encodeURIComponent(p.caseId)}`}>Open Case {p.caseNumber}</Link>
      </p>

      {state.kind === 'pending' && (
        <div className="row-actions">
          <button onClick={() => onConfirm(p)}>Confirm</button>
          <button className="secondary" onClick={() => onCancel(p)}>Cancel</button>
        </div>
      )}
      {state.kind === 'confirming' && <p><span className="spinner" aria-hidden="true" /> Saving to the CRM…</p>}
      {state.kind === 'done' && <p className="notice notice-ok">✓ {state.message}</p>}
      {state.kind === 'canceled' && <p className="muted small">Canceled. Nothing was changed.</p>}
      {state.kind === 'failed' && <ConfirmError error={state.error} />}
    </div>
  );
}

function ConfirmError({ error }: { error: ApiError }) {
  if (error.code === 'conflict') {
    return (
      <p className="notice notice-warn" role="alert">
        Not saved: this was changed by <strong>{error.changedBy}</strong> at {formatTime(error.changedAt)} after the
        proposal was made. Ask again to get a fresh proposal.
      </p>
    );
  }
  if (error.code === 'already_claimed') {
    return <p className="notice notice-warn" role="alert">Not saved: {error.owner?.name ?? 'someone else'} already owns this Case.</p>;
  }
  if (error.code === 'write_unconfirmed') {
    return <p className="notice notice-warn" role="alert">The CRM didn’t confirm the change. It may or may not have been saved; open the Case to check.</p>;
  }
  return <p className="notice notice-error" role="alert">Not saved: {error.message}</p>;
}
