// Typed calls to the backend. Every request carries the operator's email when one is picked.

export type Owner = { id: string; name: string; isQueue: boolean };
export type User = { id: string; name: string; email: string };
export type CaseListItem = {
  id: string; number: string; restaurantName: string; status: string; owner: Owner;
  ageDays: number; openTaskCount: number; version: number;
};
export type ItemStatus = 'OK' | 'TODO' | 'WARN' | 'FAIL' | 'UNKNOWN' | 'N/A';
export type TaskRef = { id: string; version: number; status: string };
export type ChecklistItem = {
  key: string; status: ItemStatus; message: string; overdueDays?: number; completable: boolean; task: TaskRef | null;
};
export type CaseDetail = {
  id: string; number: string; restaurantName: string; status: string; owner: Owner; ageDays: number;
  version: number; checklist: ChecklistItem[]; unavailable: string[];
};
export type ActivityRow = {
  id: string; at: string; operator: string; action: string; caseId: string;
  before: Record<string, unknown> | null; after: Record<string, unknown> | null; result: 'success' | 'failed'; error: string | null;
};
export type Proposal = {
  id: string; action: 'claim' | 'complete'; caseId: string; caseNumber: string; restaurantName: string;
  step: string | null; summary: string;
};
export type AgentReply = {
  reply: string; proposal: Proposal | null; usage: { modelCalls: number; crmCalls: number }; limitReached: boolean;
};

/** An error the backend answered with: {"error", "message", ...}. status 0 means the backend couldn't be reached. */
export class ApiError extends Error {
  constructor(public status: number, public code: string, message: string, public body: Record<string, unknown> = {}) {
    super(message);
  }
  get changedBy(): string | undefined { return this.body.changedBy as string | undefined; }
  get changedAt(): string | undefined { return this.body.changedAt as string | undefined; }
  get owner(): Owner | undefined { return this.body.owner as Owner | undefined; }
}

let operatorEmail: string | null = null;
export function setOperatorEmail(email: string | null) { operatorEmail = email; }

async function request<T>(method: string, path: string, body?: unknown): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json' };
  if (operatorEmail) headers['X-Operator-Email'] = operatorEmail;
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  let res: Response;
  try {
    res = await fetch(path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
  } catch {
    throw new ApiError(0, 'network', 'Onboarding Desk can’t be reached. Check that the backend is running.');
  }
  const text = await res.text();
  let data: Record<string, unknown> = {};
  try { data = text ? JSON.parse(text) : {}; } catch { /* not JSON */ }
  if (!res.ok) {
    throw new ApiError(res.status, String(data.error ?? 'error'), String(data.message ?? `Request failed (${res.status}).`), data);
  }
  return data as T;
}

export const api = {
  users: () => request<{ users: User[] }>('GET', '/api/users').then((r) => r.users),
  cases: (scope: 'all' | 'mine') => request<{ cases: CaseListItem[] }>('GET', `/api/cases?scope=${scope}`).then((r) => r.cases),
  case: (id: string) => request<CaseDetail>('GET', `/api/cases/${encodeURIComponent(id)}`),
  claim: (id: string, version: number) =>
    request<{ case: { id: string; version: number; owner: Owner } }>('POST', `/api/cases/${encodeURIComponent(id)}/claim`, { version }),
  complete: (id: string, key: string, version: number) =>
    request<{ item: ChecklistItem }>('POST', `/api/cases/${encodeURIComponent(id)}/steps/${encodeURIComponent(key)}/complete`, { version }),
  activity: (caseId: string | null, page: number, size = 25) =>
    request<{ rows: ActivityRow[]; total: number }>('GET',
      `/api/activity?page=${page}&size=${size}${caseId ? `&caseId=${encodeURIComponent(caseId)}` : ''}`),
  agentStatus: () => request<{ available: boolean; model: string | null }>('GET', '/api/agent/status'),
  ask: (message: string, history: { role: 'user' | 'assistant'; text: string }[]) =>
    request<AgentReply>('POST', '/api/agent/messages', { message, history }),
  confirm: (proposalId: string) =>
    request<{ message: string }>('POST', `/api/agent/proposals/${encodeURIComponent(proposalId)}/confirm`),
  cancel: (proposalId: string) => request<unknown>('POST', `/api/agent/proposals/${encodeURIComponent(proposalId)}/cancel`),
};

export function formatTime(iso?: string | null): string {
  if (!iso) return 'an unknown time';
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? iso : d.toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' });
}

export const STEP_LABELS: Record<string, string> = {
  claimed: 'Claimed',
  restaurant_linked: 'Restaurant created in POS',
  owner_contact: 'Owner contact',
  tax_rate: 'Tax rate',
  equipment_ordered: 'Equipment ordered',
  kickoff_held: 'Kickoff meeting held',
  online_ordering: 'Online ordering set up',
  ready: 'Ready to go live',
};
