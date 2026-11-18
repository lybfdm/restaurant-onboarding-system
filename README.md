# Onboarding Desk take-home

Start with [BRIEF.md](BRIEF.md). Then:

| File | What it is |
| --- | --- |
| `BRIEF.md` | the task, the checklist rules, what to send us |
| `openapi.yaml` | the HTTP contract your backend serves |
| `mock-crm/` | the CRM you build against: run `node mock-crm/server.mjs`, read `mock-crm/API.md` |
| `DESIGN.template.md` | copy to `DESIGN.md` and fill in: one or two pages on how it works |
| `NOTES.template.md` | copy to `NOTES.md` and fill in |

```bash
node --version              # 22 or later
node mock-crm/server.mjs    # http://127.0.0.1:4010
curl -s -H 'Authorization: Bearer dev-crm-token-7f3a9c2e' 'http://127.0.0.1:4010/v1/cases?status=open'
cd mock-crm && npm test     # the mock's own tests, if you change it
```

To see what we see, give the mock and your backend the same clock. This instant is 21:00 on Nov 9 in Chicago and
already Nov 10 in UTC:

```bash
node mock-crm/server.mjs --now 2026-11-10T03:00:00Z
TZ=UTC APP_NOW=2026-11-10T03:00:00Z PORT=8080 CRM_BASE_URL=http://127.0.0.1:4010 CRM_TOKEN=dev-crm-token-7f3a9c2e <your start command>
```

In a test, in any stack, start the mock as a process (`node mock-crm/server.mjs --port 4011 --latency 0`) and call
`POST /_admin/reset` between cases; `mock-crm/API.md` lists the other admin endpoints.

Build your app in this repository (any layout) or a new one; send us the repository as `BRIEF.md` says.
