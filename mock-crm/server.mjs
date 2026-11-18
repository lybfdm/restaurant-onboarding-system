#!/usr/bin/env node
import { parseArgs } from 'node:util';
import { pathToFileURL, fileURLToPath } from 'node:url';
import path from 'node:path';
import { startCrm } from './lib/app.mjs';

const here = path.dirname(fileURLToPath(import.meta.url));

const { values } = parseArgs({
  options: {
    port: { type: 'string', default: process.env.PORT ?? '4010' },
    host: { type: 'string', default: process.env.HOST ?? '127.0.0.1' },
    fixtures: { type: 'string', default: process.env.MOCK_CRM_FIXTURES ?? 'dev' },
    seed: { type: 'string', default: process.env.MOCK_CRM_SEED ?? 'dev' },
    now: { type: 'string', default: process.env.MOCK_CRM_NOW },
    token: { type: 'string', default: process.env.MOCK_CRM_TOKEN ?? 'dev-crm-token-7f3a9c2e' },
    limit: { type: 'string', default: process.env.MOCK_CRM_LIMIT ?? '5000' },
    latency: { type: 'string', default: process.env.MOCK_CRM_LATENCY ?? '80-250' },
    flaky: { type: 'string', default: process.env.MOCK_CRM_FLAKY ?? '0' },
    help: { type: 'boolean', short: 'h' },
  },
});

if (values.help) {
  console.log(`Usage: node server.mjs [options]

  --port      port to listen on (default 4010, or PORT)
  --host      address to bind (default 127.0.0.1; use 0.0.0.0 in Docker)
  --fixtures  "dev" or a path to a fixture module (default dev)
  --seed      seed for the generated data (default dev)
  --now       ISO instant the data is relative to (default: the real time)
  --token     bearer token clients must send (default dev-crm-token-7f3a9c2e)
  --limit     calls allowed before 429 (default 5000)
  --latency   added delay in ms, "min-max" (default 80-250; 0 for none)
  --flaky     share of GET reads that answer 503 at random (default 0)`);
  process.exit(0);
}

const fixturePath = values.fixtures === 'dev' ? path.join(here, 'fixtures', 'dev.mjs') : path.resolve(values.fixtures);
const { default: fixtures } = await import(pathToFileURL(fixturePath).href);
const [lo, hi = lo] = values.latency.split('-').map(Number);
const now = values.now ? new Date(values.now) : new Date();
if (Number.isNaN(now.getTime())) {
  console.error(`--now is not a valid instant: ${values.now}`);
  process.exit(2);
}

const { url, crm } = await startCrm({
  port: Number(values.port),
  host: values.host,
  fixtures,
  seed: values.seed,
  now,
  token: values.token,
  limit: Number(values.limit),
  latency: [lo, hi],
  flaky: Number(values.flaky),
});

const open = [...crm.store.cases.values()].filter((c) => !c.isClosed).length;
console.log(`Mock CRM listening on ${url}`);
console.log(`  fixtures ${path.basename(fixturePath)}, seed ${values.seed}, now ${now.toISOString()}`);
console.log(`  ${open} open Cases, ${crm.store.users.size} users; latency ${lo}-${hi} ms; limit ${values.limit} calls`);
console.log(`  token: send "Authorization: Bearer <token>" (see --token)`);
