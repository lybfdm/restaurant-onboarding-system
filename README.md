# Onboarding Desk

An internal tool on top of Pipeline CRM: a Spring Boot backend that serves `openapi.yaml`, a React UI, and an agent
that takes requests in plain language. The task is in [BRIEF.md](BRIEF.md); how it works is in [DESIGN.md](DESIGN.md);
decisions and gaps are in [NOTES.md](NOTES.md).

| Folder | What |
| --- | --- |
| `backend/` | Java 21, Spring Boot 3.3, Maven. No database: the activity log is in memory. |
| `frontend/` | React 18 + TypeScript + Vite. |
| `mock-crm/` | The CRM stand-in from the brief (unchanged). |

## Start the backend (one command)

Needs **Java 21**. Maven is optional: `backend/mvnw` downloads it on first run if `mvn` is not installed. Runs in the foreground, no container.

```bash
PORT=8080 CRM_BASE_URL=http://127.0.0.1:4010 CRM_TOKEN=dev-crm-token-7f3a9c2e ./start-backend.sh
```

| Variable | Required | Meaning |
| --- | --- | --- |
| `PORT` | yes | port to listen on (default 8080) |
| `CRM_BASE_URL` | yes | e.g. `http://127.0.0.1:4010` |
| `CRM_TOKEN` | yes | the CRM bearer token |
| `APP_NOW` | no | ISO instant used as "now" everywhere (the clock moves forward from it) |
| `ANTHROPIC_API_KEY` | no | enables the agent; without it the agent says it is unavailable and everything else works |
| `AGENT_MODEL` | no | Anthropic model id, default `claude-haiku-4-5` |
| `ANTHROPIC_BASE_URL` | no | default `https://api.anthropic.com` |

With the brief's shared clock:

```bash
node mock-crm/server.mjs --now 2026-11-10T03:00:00Z
TZ=UTC APP_NOW=2026-11-10T03:00:00Z PORT=8080 CRM_BASE_URL=http://127.0.0.1:4010 CRM_TOKEN=dev-crm-token-7f3a9c2e ./start-backend.sh
```

## Start the UI

```bash
cd frontend
npm install
npm run dev            # http://localhost:5173, forwards /api to http://localhost:8080
# another backend:  BACKEND_URL=http://localhost:9090 npm run dev
```

Pick who you are in the top-right corner. The choice is kept in the browser.

## Tests

```bash
cd backend && ./mvnw test
```

- `checklist/*Test`: every checklist rule and its edge cases, the tax-rate parser, Chicago dates. No CRM needed.
- `service/AgainstMockCrmTest`: starts `node mock-crm/server.mjs` on a free port (latency 0, the brief's clock), calls
  `/_admin/reset` before each test, and checks call budgets, conflicts, already-claimed, the 504 write, an outage,
  and the activity log.
- `agent/AgentServiceTest`: the agent loop with a scripted stand-in for the model: confirm-before-write, one-time
  proposals, conflict on confirm, the 6-model-call / 10-CRM-call ceiling, injected text, and that no contact data,
  tax text or token reaches the model.

The tests against the mock need `node` (22+) on the PATH. Without it, they skip themselves.

```bash
cd frontend && npm run typecheck && npm run build
```
