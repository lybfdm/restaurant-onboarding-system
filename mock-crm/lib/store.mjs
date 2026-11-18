export const INTEGRATION_USER = Object.freeze({ id: 'usr_integration', name: 'Integration User' });

export const TASK_STATUSES = ['Not Started', 'In Progress', 'Completed', 'Canceled'];

const byCreated = (a, b) => (a.createdAt < b.createdAt ? -1 : a.createdAt > b.createdAt ? 1 : a.id < b.id ? -1 : 1);

export function createStore(dataset, clock) {
  const users = new Map(dataset.users.map((u) => [u.id, { ...u }]));
  const queues = new Map(dataset.queues.map((q) => [q.id, { ...q }]));
  const accounts = new Map(dataset.accounts.map((a) => [a.id, structuredClone(a)]));
  const deals = new Map(dataset.deals.map((d) => [d.id, structuredClone(d)]));
  const cases = new Map(dataset.cases.map((c) => [c.id, { ...c, version: 1 }]));
  const tasks = new Map(dataset.tasks.map((t) => [t.id, { ...t, version: 1 }]));
  const tasksByCase = new Map();
  for (const t of [...tasks.values()].sort(byCreated)) {
    if (!tasksByCase.has(t.caseId)) tasksByCase.set(t.caseId, []);
    tasksByCase.get(t.caseId).push(t.id);
  }
  const writes = [];
  const idempotency = new Map();

  const personOf = (id) => {
    if (id === INTEGRATION_USER.id) return { ...INTEGRATION_USER };
    const u = users.get(id);
    return u ? { id: u.id, name: u.name } : null;
  };

  const ownerOf = (id) => {
    const u = users.get(id);
    if (u) return { id: u.id, name: u.name, type: 'user' };
    const q = queues.get(id);
    if (q) return { id: q.id, name: q.name, type: 'queue' };
    return null;
  };

  const views = {
    case(c) {
      const account = accounts.get(c.accountId);
      return {
        id: c.id,
        number: c.number,
        status: c.status,
        isClosed: c.isClosed,
        createdAt: c.createdAt,
        account: account ? { id: account.id, name: account.name } : null,
        dealId: c.dealId,
        owner: ownerOf(c.ownerId),
        version: c.version,
        lastModifiedBy: personOf(c.lastModifiedById),
        lastModifiedAt: c.lastModifiedAt,
      };
    },
    task(t) {
      return {
        id: t.id,
        caseId: t.caseId,
        subject: t.subject,
        status: t.status,
        dueDate: t.dueDate,
        createdAt: t.createdAt,
        completedAt: t.completedAt,
        version: t.version,
        lastModifiedBy: personOf(t.lastModifiedById),
        lastModifiedAt: t.lastModifiedAt,
      };
    },
    account(a) {
      return { id: a.id, name: a.name, restaurantId: a.restaurantId, city: a.city, contacts: structuredClone(a.contacts) };
    },
    deal(d) {
      return { id: d.id, accountId: d.accountId, name: d.name, taxRate: d.taxRate, lineItems: structuredClone(d.lineItems) };
    },
    user(u) {
      return { id: u.id, name: u.name, email: u.email, active: u.active };
    },
  };

  function validate(kind, changes) {
    const allowed = kind === 'case' ? ['ownerId'] : ['status'];
    const unknown = Object.keys(changes).filter((k) => !allowed.includes(k));
    if (unknown.length) return `Unknown field: ${unknown.join(', ')}. This endpoint accepts ${allowed.join(', ')}.`;
    if (Object.keys(changes).length === 0) return `Send at least one of: ${allowed.join(', ')}.`;
    if (kind === 'case') {
      const u = users.get(changes.ownerId);
      if (!(u && u.active) && !queues.has(changes.ownerId)) return 'ownerId must be an active user or a queue.';
    }
    if (kind === 'task' && !TASK_STATUSES.includes(changes.status)) return `status must be one of: ${TASK_STATUSES.join(', ')}.`;
    return null;
  }

  function apply(kind, record, changes, byId) {
    const before = {};
    for (const [k, v] of Object.entries(changes)) {
      before[k] = record[k];
      record[k] = v;
    }
    if (kind === 'task' && 'status' in changes) {
      record.completedAt = changes.status === 'Completed' ? clock().toISOString() : null;
    }
    record.version += 1;
    record.lastModifiedById = byId;
    record.lastModifiedAt = clock().toISOString();
    return before;
  }

  function patch(kind, id, changes, { ifMatch, idempotencyKey, fingerprint }) {
    if (idempotencyKey) {
      const seen = idempotency.get(idempotencyKey);
      if (seen) {
        if (seen.fingerprint !== fingerprint) {
          return { status: 422, body: { error: 'idempotency_key_reused', message: 'This Idempotency-Key was already used for a different request.' } };
        }
        return seen.response;
      }
    }
    const map = kind === 'case' ? cases : tasks;
    const record = map.get(id);
    if (!record) return { status: 404, body: { error: 'not_found', message: `No ${kind} ${id}.` } };
    if (ifMatch === undefined || ifMatch === null || ifMatch === '') {
      return { status: 428, body: { error: 'precondition_required', message: 'Send If-Match with the version you read.' } };
    }
    if (Number(String(ifMatch).replace(/^W\//, '').replaceAll('"', '')) !== record.version) {
      return {
        status: 412,
        body: {
          error: 'version_mismatch',
          message: `The ${kind} changed since version ${ifMatch}.`,
          currentVersion: record.version,
          lastModifiedBy: personOf(record.lastModifiedById),
          lastModifiedAt: record.lastModifiedAt,
        },
      };
    }
    const problem = validate(kind, changes);
    if (problem) return { status: 400, body: { error: 'invalid_request', message: problem } };

    const before = apply(kind, record, changes, INTEGRATION_USER.id);
    writes.push({ at: record.lastModifiedAt, kind, id, before, after: { ...changes }, idempotencyKey: idempotencyKey ?? null, version: record.version });
    const response = { status: 200, body: views[kind](record) };
    if (idempotencyKey) idempotency.set(idempotencyKey, { fingerprint, response });
    if (record.fault === 'write504' && !record.faultSpent) {
      record.faultSpent = true;
      return { status: 504, body: { error: 'gateway_timeout', message: 'The request timed out. It may have been applied.' } };
    }
    return response;
  }

  function touch(kind, id, { by, set = {} } = {}) {
    const map = kind === 'case' ? cases : tasks;
    const record = map.get(id);
    if (!record) return { status: 404, body: { error: 'not_found' } };
    if (Object.keys(set).length) {
      const problem = validate(kind, set);
      if (problem) return { status: 400, body: { error: 'invalid_request', message: problem } };
    }
    const actor = by && users.has(by) ? by : [...users.keys()].at(-1);
    apply(kind, record, set, actor);
    return { status: 200, body: views[kind](record) };
  }

  return {
    users, queues, accounts, deals, cases, tasks, tasksByCase, writes, views,
    patch, touch, ownerOf,
    openTaskCount(caseId) {
      return (tasksByCase.get(caseId) ?? []).filter((tid) => {
        const s = tasks.get(tid).status;
        return s !== 'Completed' && s !== 'Canceled';
      }).length;
    },
    sortedCases() {
      return [...cases.values()].sort(byCreated);
    },
  };
}
