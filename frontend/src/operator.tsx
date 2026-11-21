import { createContext, ReactNode, useCallback, useContext, useEffect, useState } from 'react';
import { api, ApiError, setOperatorEmail, User } from './api';

// "Who am I": there is no login, the person picks themselves from the CRM's active users.

type OperatorState = {
  users: User[];
  me: User | null;
  loading: boolean;
  error: ApiError | null;
  pick: (email: string | null) => void;
  reload: () => void;
};

const Ctx = createContext<OperatorState | null>(null);
const STORAGE_KEY = 'onboarding-desk.operator';

function readStored(): string | null {
  try { return localStorage.getItem(STORAGE_KEY); } catch { return null; }
}

export function OperatorProvider({ children }: { children: ReactNode }) {
  const [users, setUsers] = useState<User[]>([]);
  const [email, setEmail] = useState<string | null>(readStored());
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<ApiError | null>(null);

  setOperatorEmail(email);

  const reload = useCallback(() => {
    setLoading(true);
    setError(null);
    api.users()
      .then(setUsers)
      .catch((e: ApiError) => setError(e))
      .finally(() => setLoading(false));
  }, []);

  useEffect(reload, [reload]);

  const pick = (next: string | null) => {
    setEmail(next);
    setOperatorEmail(next);
    try { next ? localStorage.setItem(STORAGE_KEY, next) : localStorage.removeItem(STORAGE_KEY); } catch { /* private mode */ }
  };

  // A stored email that is no longer an active user is dropped once the list is known.
  const me = users.find((u) => u.email.toLowerCase() === email?.toLowerCase()) ?? null;
  useEffect(() => {
    if (!loading && !error && email && users.length > 0 && !me) pick(null);
  }, [loading, error, email, users, me]);

  return <Ctx.Provider value={{ users, me, loading, error, pick, reload }}>{children}</Ctx.Provider>;
}

export function useOperator(): OperatorState {
  const v = useContext(Ctx);
  if (!v) throw new Error('useOperator outside OperatorProvider');
  return v;
}

export function OperatorPicker() {
  const { users, me, loading, error, pick, reload } = useOperator();
  if (error) {
    return (
      <span className="picker-error" role="alert">
        Couldn’t load people. <button className="link" onClick={reload}>Retry</button>
      </span>
    );
  }
  return (
    <label className="picker">
      <span className="picker-label">I am</span>
      <select value={me?.email ?? ''} disabled={loading} onChange={(e) => pick(e.target.value || null)}>
        <option value="">{loading ? 'Loading…' : 'Pick yourself…'}</option>
        {users.map((u) => <option key={u.id} value={u.email}>{u.name}</option>)}
      </select>
    </label>
  );
}
