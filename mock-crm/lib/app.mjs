import http from 'node:http';
import { createBuilder } from './build.mjs';
import { createStore } from './store.mjs';

const CASE_PAGE = 50;
const TASK_PAGE = 100;
const BATCH_MAX = 10;
const COUNT_IDS_MAX = 100;
const BODY_MAX = 64 * 1024;

const json = (status, body) => ({ status, body });
const notFound = (what) => json(404, { error: 'not_found', message: `${what} not found.` });
const badRequest = (message) => json(400, { error: 'invalid_request', message });

function encodeCursor(value) {
  return Buffer.from(JSON.stringify(value)).toString('base64url');
}

function decodeCursor(text, scope) {
  try {
    const value = JSON.parse(Buffer.from(text, 'base64url').toString('utf8'));
    if (value.s !== scope || !Number.isInteger(value.o) || value.o < 0) return null;
    return value.o;
  } catch {
    return null;
  }
}

export function createCrm({
  fixtures,
  seed = 'dev',
  now = new Date(),
  token = 'dev-crm-token-7f3a9c2e',
  limit = 5000,
  latency = [0, 0],
  flaky = 0,
} = {}) {
  const startedAt = Date.now();
  const nowMs = new Date(now).getTime();
  const clock = () => new Date(nowMs + (Date.now() - startedAt));
  let store;
  let stats;
  let usage = 0;
  const mode = { down: false, latency: [...latency], flaky };

  function reset() {
    const builder = createBuilder({ seed, now: new Date(nowMs).toISOString() });
    fixtures(builder);
    store = createStore(builder.dataset(), clock);
    stats = { total: 0, byRoute: {}, batchParts: 0 };
    usage = 0;
    mode.down = false;
    mode.latency = [...latency];
    mode.flaky = flaky;
  }
  reset();

  const count = (label) => {
    stats.total += 1;
    stats.byRoute[label] = (stats.byRoute[label] ?? 0) + 1;
  };

  const routes = [
    ['GET', /^\/v1\/cases$/, 'GET /v1/cases', listCases],
    ['GET', /^\/v1\/cases\/([^/]+)$/, 'GET /v1/cases/{id}', getCase],
    ['GET', /^\/v1\/cases\/([^/]+)\/tasks$/, 'GET /v1/cases/{id}/tasks', listCaseTasks],
    ['PATCH', /^\/v1\/cases\/([^/]+)$/, 'PATCH /v1/cases/{id}', patchCase],
    ['GET', /^\/v1\/accounts\/([^/]+)$/, 'GET /v1/accounts/{id}', getAccount],
    ['GET', /^\/v1\/deals\/([^/]+)$/, 'GET /v1/deals/{id}', getDeal],
    ['PATCH', /^\/v1\/tasks\/([^/]+)$/, 'PATCH /v1/tasks/{id}', patchTask],
    ['GET', /^\/v1\/task-counts$/, 'GET /v1/task-counts', taskCounts],
    ['GET', /^\/v1\/users$/, 'GET /v1/users', listUsers],
    ['POST', /^\/v1\/batch$/, 'POST /v1/batch', batch],
  ];

  function match(method, pathname) {
    for (const [m, re, label, fn] of routes) {
      const found = pathname.match(re);
      if (found && m === method) return { label, fn, params: found.slice(1).map(decodeURIComponent) };
    }
    const pathKnown = routes.some(([, re]) => re.test(pathname));
    return { label: `${method} ${pathname}`, fn: pathKnown ? methodNotAllowed : unknownRoute, params: [] };
  }

  function methodNotAllowed() {
    return json(405, { error: 'method_not_allowed', message: 'This path does not accept that method.' });
  }

  function unknownRoute() {
    return notFound('Route');
  }

  function listCases({ query }) {
    const status = query.get('status') ?? 'all';
    if (!['open', 'closed', 'all'].includes(status)) return badRequest('status must be open, closed or all.');
    const ownerId = query.get('ownerId');
    const scope = `cases:${status}:${ownerId ?? ''}`;
    let offset = 0;
    if (query.get('cursor')) {
      offset = decodeCursor(query.get('cursor'), scope);
      if (offset === null) return badRequest('cursor is not valid for this query.');
    }
    const all = store.sortedCases().filter((c) =>
      (status === 'all' || (status === 'open') === !c.isClosed) && (!ownerId || c.ownerId === ownerId));
    const page = all.slice(offset, offset + CASE_PAGE);
    const next = offset + CASE_PAGE < all.length ? encodeCursor({ s: scope, o: offset + CASE_PAGE }) : null;
    return json(200, { records: page.map(store.views.case), totalSize: all.length, nextCursor: next });
  }

  function getCase({ params: [id] }) {
    const c = store.cases.get(id);
    return c ? json(200, store.views.case(c)) : notFound(`Case ${id}`);
  }

  function listCaseTasks({ params: [id], query }) {
    if (!store.cases.has(id)) return notFound(`Case ${id}`);
    const scope = `tasks:${id}`;
    let offset = 0;
    if (query.get('cursor')) {
      offset = decodeCursor(query.get('cursor'), scope);
      if (offset === null) return badRequest('cursor is not valid for this query.');
    }
    const ids = store.tasksByCase.get(id) ?? [];
    const page = ids.slice(offset, offset + TASK_PAGE).map((tid) => store.views.task(store.tasks.get(tid)));
    const next = offset + TASK_PAGE < ids.length ? encodeCursor({ s: scope, o: offset + TASK_PAGE }) : null;
    return json(200, { records: page, totalSize: ids.length, nextCursor: next });
  }

  function getAccount({ params: [id] }) {
    const a = store.accounts.get(id);
    return a ? json(200, store.views.account(a)) : notFound(`Account ${id}`);
  }

  function getDeal({ params: [id] }) {
    const d = store.deals.get(id);
    if (!d) return notFound(`Deal ${id}`);
    if (d.fault === 'read500') return json(500, { error: 'internal_error', message: 'Something went wrong on our side.' });
    return json(200, store.views.deal(d));
  }

  function taskCounts({ query }) {
    const raw = query.get('caseIds');
    if (!raw) return badRequest('caseIds is required.');
    const ids = [...new Set(raw.split(',').map((s) => s.trim()).filter(Boolean))];
    if (ids.length > COUNT_IDS_MAX) return badRequest(`At most ${COUNT_IDS_MAX} caseIds per request.`);
    if ((query.get('status') ?? 'open') !== 'open') return badRequest('status must be open.');
    const counts = {};
    const unknownIds = [];
    for (const id of ids) {
      if (store.cases.has(id)) counts[id] = store.openTaskCount(id);
      else unknownIds.push(id);
    }
    return json(200, { counts, unknownIds });
  }

  function listUsers({ query }) {
    const email = query.get('email')?.trim().toLowerCase();
    const records = [...store.users.values()]
      .filter((u) => !email || u.email.toLowerCase() === email)
      .map(store.views.user);
    return json(200, { records, totalSize: records.length, nextCursor: null });
  }

  function writeOptions(headers, body, path) {
    return {
      ifMatch: headers['if-match'],
      idempotencyKey: headers['idempotency-key'] || undefined,
      fingerprint: `${path}:${JSON.stringify(body)}`,
    };
  }

  function patchCase({ params: [id], body, headers, path }) {
    if (!isObject(body)) return badRequest('Send a JSON object.');
    return store.patch('case', id, body, writeOptions(headers, body, path));
  }

  function patchTask({ params: [id], body, headers, path }) {
    if (!isObject(body)) return badRequest('Send a JSON object.');
    return store.patch('task', id, body, writeOptions(headers, body, path));
  }

  function batch({ body }) {
    if (!isObject(body) || !Array.isArray(body.requests)) return badRequest('Send {"requests": [...]}.');
    const { requests } = body;
    if (requests.length === 0 || requests.length > BATCH_MAX) return badRequest(`Send 1 to ${BATCH_MAX} requests.`);
    const ids = new Set();
    for (const r of requests) {
      if (!isObject(r) || typeof r.id !== 'string' || typeof r.path !== 'string') return badRequest('Each request needs an id and a path.');
      if (ids.has(r.id)) return badRequest(`Duplicate request id: ${r.id}.`);
      ids.add(r.id);
      if ((r.method ?? 'GET') !== 'GET') return badRequest('A batch holds GET requests only.');
      if (!r.path.startsWith('/v1/') || r.path.startsWith('/v1/batch')) return badRequest(`Not allowed in a batch: ${r.path}.`);
    }
    const responses = requests.map((r) => {
      stats.batchParts += 1;
      const url = new URL(r.path, 'http://crm.local');
      const route = match('GET', url.pathname);
      if (mode.flaky && Math.random() < mode.flaky) return { id: r.id, status: 503, body: { error: 'service_unavailable', message: 'Try again shortly.' } };
      const out = route.fn({ params: route.params, query: url.searchParams, body: null, headers: {}, path: url.pathname });
      return { id: r.id, status: out.status, body: out.body };
    });
    return json(200, { responses });
  }

  async function handler(req, res) {
    const url = new URL(req.url, 'http://crm.local');
    if (url.pathname.startsWith('/_admin/')) return send(res, await admin(req, url));
    if (url.pathname === '/health') return send(res, json(200, { ok: true }));
    if (!url.pathname.startsWith('/v1/')) return send(res, notFound('Route'));

    const route = match(req.method, url.pathname);
    count(route.label);
    usage += 1;
    const usageHeader = { 'X-Api-Usage': `used=${usage}; limit=${limit}` };

    const [lo, hi] = mode.latency;
    if (hi > 0) await new Promise((r) => setTimeout(r, lo + Math.random() * (hi - lo)));

    if (req.headers.authorization !== `Bearer ${token}`) {
      return send(res, json(401, { error: 'unauthorized', message: 'Send Authorization: Bearer <token>.' }), usageHeader);
    }
    if (mode.down) return send(res, json(503, { error: 'service_unavailable', message: 'The CRM is unavailable.' }), usageHeader);
    if (usage > limit) return send(res, json(429, { error: 'limit_exceeded', message: `Daily API limit of ${limit} calls reached.` }), usageHeader);
    if (req.method === 'GET' && mode.flaky && Math.random() < mode.flaky) {
      return send(res, json(503, { error: 'service_unavailable', message: 'Try again shortly.' }), usageHeader);
    }

    let body = null;
    if (req.method === 'POST' || req.method === 'PATCH') {
      const parsed = await readJson(req);
      if (parsed.error) return send(res, badRequest(parsed.error), usageHeader);
      body = parsed.value;
    }
    const out = route.fn({ params: route.params, query: url.searchParams, body, headers: req.headers, path: url.pathname });
    return send(res, out, usageHeader);
  }

  async function admin(req, url) {
    const path = url.pathname;
    if (req.method === 'GET' && path === '/_admin/stats') return json(200, structuredClone(stats));
    if (req.method === 'GET' && path === '/_admin/writes') return json(200, { writes: structuredClone(store.writes) });
    if (req.method === 'GET' && path.startsWith('/_admin/records/')) {
      const [, , , kind, id] = path.split('/');
      const map = { case: store.cases, task: store.tasks, account: store.accounts, deal: store.deals }[kind];
      const record = map?.get(decodeURIComponent(id ?? ''));
      if (!record) return notFound('Record');
      const view = store.views[kind](record);
      if (kind === 'case') view.openTaskCount = store.openTaskCount(record.id);
      return json(200, view);
    }
    if (req.method !== 'POST') return notFound('Admin route');
    const parsed = await readJson(req);
    const body = parsed.value ?? {};
    if (path === '/_admin/stats/reset') {
      stats = { total: 0, byRoute: {}, batchParts: 0 };
      return json(200, { ok: true });
    }
    if (path === '/_admin/reset') {
      reset();
      return json(200, { ok: true });
    }
    if (path === '/_admin/mode') {
      if (typeof body.down === 'boolean') mode.down = body.down;
      if (Array.isArray(body.latencyMs)) mode.latency = body.latencyMs.map(Number);
      if (typeof body.flaky === 'number') mode.flaky = body.flaky;
      return json(200, { mode });
    }
    if (path === '/_admin/touch') {
      if (!['case', 'task'].includes(body.kind) || typeof body.id !== 'string') return badRequest('Send {"kind": "case"|"task", "id": "..."}.');
      return store.touch(body.kind, body.id, { by: body.by, set: body.set ?? {} });
    }
    return notFound('Admin route');
  }

  return {
    handler,
    reset,
    get store() { return store; },
    get stats() { return stats; },
    token,
  };
}

function isObject(v) {
  return v !== null && typeof v === 'object' && !Array.isArray(v);
}

function readJson(req) {
  return new Promise((resolve) => {
    const chunks = [];
    let size = 0;
    req.on('data', (c) => {
      size += c.length;
      if (size <= BODY_MAX) chunks.push(c);
    });
    req.on('end', () => {
      if (size > BODY_MAX) return resolve({ error: 'Body too large.' });
      const text = Buffer.concat(chunks).toString('utf8');
      if (!text) return resolve({ value: null });
      try {
        resolve({ value: JSON.parse(text) });
      } catch {
        resolve({ error: 'Body is not valid JSON.' });
      }
    });
    req.on('error', () => resolve({ error: 'Could not read the body.' }));
  });
}

function send(res, { status, body }, headers = {}) {
  res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8', ...headers });
  res.end(JSON.stringify(body));
}

export async function startCrm({ port = 0, host = '127.0.0.1', ...options } = {}) {
  const crm = createCrm(options);
  const server = http.createServer((req, res) => {
    crm.handler(req, res).catch(() => {
      if (!res.headersSent) send(res, { status: 500, body: { error: 'internal_error', message: 'Mock CRM bug.' } });
    });
  });
  await new Promise((resolve) => server.listen(port, host, resolve));
  const address = server.address();
  return {
    crm,
    url: `http://${host}:${address.port}`,
    close: () => new Promise((resolve) => {
      server.close(resolve);
      server.closeAllConnections();
    }),
  };
}
