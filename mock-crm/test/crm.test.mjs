import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { startCrm } from '../lib/app.mjs';
import { createBuilder } from '../lib/build.mjs';
import devFixtures from '../fixtures/dev.mjs';

const TOKEN = 'test-token';
let crm;

before(async () => {
  crm = await startCrm({ fixtures: devFixtures, seed: 'dev', now: new Date('2026-11-10T03:00:00Z'), token: TOKEN });
});
after(() => crm.close());

const call = async (method, path, { body, headers = {}, auth = true } = {}) => {
  const res = await fetch(crm.url + path, {
    method,
    headers: { ...(auth ? { Authorization: `Bearer ${TOKEN}` } : {}), ...(body ? { 'Content-Type': 'application/json' } : {}), ...headers },
    body: body ? JSON.stringify(body) : undefined,
  });
  return { status: res.status, headers: res.headers, body: await res.json() };
};
const admin = (method, path, body) => call(method, `/_admin${path}`, { body, auth: false });

test('the same seed and now build the same data', () => {
  const build = () => {
    const b = createBuilder({ seed: 'dev', now: '2026-11-10T03:00:00Z' });
    devFixtures(b);
    return JSON.stringify(b.dataset());
  };
  assert.equal(build(), build());
});

test('a request without the token is refused and still counted', async () => {
  await admin('POST', '/stats/reset');
  const res = await call('GET', '/v1/users', { auth: false });
  assert.equal(res.status, 401);
  assert.equal((await admin('GET', '/stats')).body.total, 1);
});

test('cases page with a cursor and carry X-Api-Usage', async () => {
  const first = await call('GET', '/v1/cases?status=open');
  assert.equal(first.status, 200);
  assert.match(first.headers.get('x-api-usage'), /^used=\d+; limit=5000$/);
  assert.equal(first.body.records.length, 50);
  assert.equal(first.body.totalSize, 61);
  const second = await call('GET', `/v1/cases?status=open&cursor=${first.body.nextCursor}`);
  assert.equal(second.body.records.length, 11);
  assert.equal(second.body.nextCursor, null);
  const ids = new Set([...first.body.records, ...second.body.records].map((c) => c.id));
  assert.equal(ids.size, 61);
  const bad = await call('GET', `/v1/cases?status=closed&cursor=${first.body.nextCursor}`);
  assert.equal(bad.status, 400);
});

test('a batch counts as one call and each part keeps its own status', async () => {
  const deal = [...crm.crm.store.deals.values()].find((d) => d.fault === 'read500');
  const kase = [...crm.crm.store.cases.values()].find((c) => c.dealId === deal.id);
  await admin('POST', '/stats/reset');
  const res = await call('POST', '/v1/batch', {
    body: { requests: [
      { id: 'account', path: `/v1/accounts/${kase.accountId}` },
      { id: 'deal', path: `/v1/deals/${deal.id}` },
      { id: 'tasks', path: `/v1/cases/${kase.id}/tasks` },
      { id: 'missing', path: '/v1/accounts/acc_9999' },
    ] },
  });
  assert.equal(res.status, 200);
  assert.deepEqual(res.body.responses.map((r) => [r.id, r.status]), [['account', 200], ['deal', 500], ['tasks', 200], ['missing', 404]]);
  const stats = (await admin('GET', '/stats')).body;
  assert.equal(stats.total, 1);
  assert.equal(stats.batchParts, 4);
});

test('a batch refuses writes and more than 10 parts', async () => {
  const many = Array.from({ length: 11 }, (_, i) => ({ id: `r${i}`, path: '/v1/users' }));
  assert.equal((await call('POST', '/v1/batch', { body: { requests: many } })).status, 400);
  assert.equal((await call('POST', '/v1/batch', { body: { requests: [{ id: 'w', method: 'PATCH', path: '/v1/tasks/tsk_0001' }] } })).status, 400);
});

test('task pages hold 100 records', async () => {
  const big = [...crm.crm.store.tasksByCase.entries()].find(([, ids]) => ids.length > 100);
  const first = await call('GET', `/v1/cases/${big[0]}/tasks`);
  assert.equal(first.body.records.length, 100);
  assert.ok(first.body.nextCursor);
  const second = await call('GET', `/v1/cases/${big[0]}/tasks?cursor=${first.body.nextCursor}`);
  assert.equal(first.body.records.length + second.body.records.length, big[1].length);
});

test('task counts take up to 100 ids', async () => {
  const ids = [...crm.crm.store.cases.keys()];
  const res = await call('GET', `/v1/task-counts?caseIds=${ids.slice(0, 3).join(',')},cas_9999`);
  assert.equal(Object.keys(res.body.counts).length, 3);
  assert.deepEqual(res.body.unknownIds, ['cas_9999']);
  const tooMany = Array.from({ length: 101 }, (_, i) => `cas_${i}`).join(',');
  assert.equal((await call('GET', `/v1/task-counts?caseIds=${tooMany}`)).status, 400);
});

test('a write needs If-Match, and a stale version answers 412 naming who changed it', async () => {
  const task = [...crm.crm.store.tasks.values()].find((t) => t.status === 'Not Started' && !t.fault);
  assert.equal((await call('PATCH', `/v1/tasks/${task.id}`, { body: { status: 'Completed' } })).status, 428);
  const touched = await admin('POST', '/touch', { kind: 'task', id: task.id, by: 'usr_0002' });
  assert.equal(touched.body.version, 2);
  const stale = await call('PATCH', `/v1/tasks/${task.id}`, { body: { status: 'Completed' }, headers: { 'If-Match': '1' } });
  assert.equal(stale.status, 412);
  assert.equal(stale.body.lastModifiedBy.name, 'Ben Carter');
  assert.equal(stale.body.currentVersion, 2);
  const ok = await call('PATCH', `/v1/tasks/${task.id}`, { body: { status: 'Completed' }, headers: { 'If-Match': '2' } });
  assert.equal(ok.status, 200);
  assert.equal(ok.body.status, 'Completed');
  assert.equal(ok.body.version, 3);
  assert.equal(ok.body.lastModifiedBy.name, 'Integration User');
  assert.ok(ok.body.completedAt);
});

test('a write with an unknown field or value is refused', async () => {
  const kase = [...crm.crm.store.cases.values()][0];
  const v = kase.version;
  assert.equal((await call('PATCH', `/v1/cases/${kase.id}`, { body: { status: 'Closed' }, headers: { 'If-Match': String(v) } })).status, 400);
  assert.equal((await call('PATCH', `/v1/cases/${kase.id}`, { body: { ownerId: 'usr_0009' }, headers: { 'If-Match': String(v) } })).status, 400);
});

test('a 504 after applying is replayed as 200 for the same Idempotency-Key', async () => {
  const task = [...crm.crm.store.tasks.values()].find((t) => t.fault === 'write504');
  const headers = { 'If-Match': String(task.version), 'Idempotency-Key': 'k-504' };
  const first = await call('PATCH', `/v1/tasks/${task.id}`, { body: { status: 'Completed' }, headers });
  assert.equal(first.status, 504);
  const retry = await call('PATCH', `/v1/tasks/${task.id}`, { body: { status: 'Completed' }, headers });
  assert.equal(retry.status, 200);
  assert.equal(retry.body.status, 'Completed');
  const reused = await call('PATCH', `/v1/tasks/${task.id}`, { body: { status: 'Canceled' }, headers });
  assert.equal(reused.status, 422);
  const writes = (await admin('GET', '/writes')).body.writes.filter((w) => w.id === task.id);
  assert.equal(writes.length, 1);
});

test('admin calls are not counted, and outage mode answers 503', async () => {
  await admin('POST', '/stats/reset');
  await admin('GET', '/stats');
  await admin('POST', '/mode', { down: true });
  assert.equal((await call('GET', '/v1/users')).status, 503);
  await admin('POST', '/mode', { down: false });
  assert.equal((await admin('GET', '/stats')).body.total, 1);
});

test('a reset ends an outage and puts latency and random 503s back as the mock was started', async () => {
  await admin('POST', '/mode', { down: true, latencyMs: [5, 5], flaky: 1 });
  await admin('POST', '/reset');
  assert.equal((await call('GET', '/v1/users')).status, 200);
  assert.deepEqual((await admin('POST', '/mode', {})).body.mode, { down: false, latency: [0, 0], flaky: 0 });
});

test('the call limit answers 429', async () => {
  const small = await startCrm({ fixtures: devFixtures, token: TOKEN, limit: 2 });
  const get = () => fetch(`${small.url}/v1/users`, { headers: { Authorization: `Bearer ${TOKEN}` } });
  assert.equal((await get()).status, 200);
  assert.equal((await get()).status, 200);
  assert.equal((await get()).status, 429);
  await small.close();
});
