# Design

## How a request flows

```
Browser (React)  --/api, X-Operator-Email-->  ApiController / AgentController   (web: parse, shape, map errors)
                                                   |
                                    CaseService / WriteService / AgentService  (service: reads, writes, agent loop)
                                                   |                \
                                          ChecklistRules (pure)      ActivityLog (in memory)
                                                   |
                                    CrmClient  --CallBudget.charge()-->  Pipeline CRM
```

Case page (`GET /api/cases/{id}`):

1. `CaseService.load` reads the Case (`GET /v1/cases/{id}`): 404 → 404, failure → 503.
2. One `POST /v1/batch` reads the Account, the Deal (if `dealId`) and the first page of Tasks. Each part is
   `Source.loaded / absent / unavailable`. If the whole batch fails, all three are unavailable and the answer is still 200.
3. One `GET .../tasks?cursor=` per extra page. If a page fails, the Tasks are unavailable (never partial).
4. `ChecklistRules.evaluate(inputs, todayInChicago)` builds the eight items.

**All checklist rules are in `checklist/ChecklistRules.java`**, with `TaxRate` (parsing) and `ChicagoDates`. They are
pure functions, with no I/O, no clock and no Spring. The API, the complete endpoint (to answer with the item as it is
after the write) and the agent's tools all call them.

"Today" is the Chicago calendar date of the app clock (`APP_NOW`, moving forward, or real time), never the machine's zone.

## CRM calls per endpoint

| Endpoint | CRM calls, in order | Total | Budget |
| --- | --- | --- | --- |
| `GET /api/health` | none | 0 | 0 |
| `GET /api/users` | `GET /v1/users` | 1 | 1 |
| `GET /api/cases?scope=all` | `GET /v1/cases?status=open` per page; one batch of up to 10 `task-counts` parts (100 ids each) | pages + ⌈n/1000⌉ | pages + ⌈n/100⌉ + 1 |
| `GET /api/cases?scope=mine` | operator lookup (cached 60 s); `GET /v1/cases?status=open&ownerId=` per page; counts batch | ≤ pages + 2 | same |
| `GET /api/cases/{id}` | case; batch(account, deal, tasks); extra task pages | 2 + extra pages | 2 + extra pages |
| `POST …/claim` | batch(users?email, case), or just the case if the operator is cached; `PATCH` case | 2 | 3 |
| `POST …/steps/{key}/complete` | batch(users?email if not cached, case, tasks); extra task pages; deal (online_ordering only); `PATCH` task | 2–3 + extra pages | 3 + extra pages |

The spare call on writes pays for one safe retry after a 504 (below). Every call goes through `CrmClient.send`, which
charges the thread's `CallBudget`. The tests assert each budget with the mock's `/_admin/stats`.

## Failures and conflicts

| Situation | Answer | Activity log |
| --- | --- | --- |
| Account, Deal or Tasks can't be read | 200, affected items `UNKNOWN`, `unavailable: [...]` | n/a (read) |
| The Case itself can't be read / CRM down / 429 / bad token | 503 `crm_unavailable`, readable message | write attempts: `failed`, `crm_unavailable` (also when it stopped before the write) |
| Version the UI showed ≠ current (seen on our read) | 409 `conflict` with `changedBy`, `changedAt`; nothing sent | `failed`, `conflict` |
| CRM answers 412 to our `If-Match` (changed in between) | 409 `conflict` with the CRM's `lastModifiedBy` | `failed`, `conflict` |
| Another person owns the Case | 409 `already_claimed` with `owner` | `failed`, `already_claimed` |
| Step has no Task | 409 `no_task` | `failed`, `no_task` |
| Already the operator's / already completed | 200, nothing written | not logged (nothing attempted) |
| Write times out (504, timeout, broken connection) | retry **once with the same Idempotency-Key** if the budget allows: the CRM returns the first result without applying twice, or applies it now. Then success, conflict, or 503 `write_unconfirmed` | `success`, or `failed` with `write_unconfirmed` (we never claim a success we didn't see) |

Every write sends `If-Match` with the version the person saw, so the CRM itself refuses anything changed after our
read. The CRM records every write as "Integration User", so the activity log is where the person's email is kept.
Logs carry ids, routes, statuses and counts. `Contact` and `Deal` override `toString()`, so a contact's email or
phone and the tax text can't end up in a log line by accident. Query strings (they hold emails) are stripped from
logged routes.

## The agent

Endpoints: `GET /api/agent/status`, `POST /api/agent/messages {message, history}` → `{reply, proposal, usage,
limitReached}`, `POST /api/agent/proposals/{id}/confirm`, `POST /api/agent/proposals/{id}/cancel`.

Tools (in `AgentTools`, reading through `CaseService` and `ChecklistRules`):

| Tool | Returns |
| --- | --- |
| `find_cases {query?, filter: all/unclaimed/mine, sort}` | ≤ 10 Cases: id, number, restaurant name, owner name or "unclaimed", age, open tasks, total matched |
| `get_case {case}` | the checklist: step, status, message, overdueDays, completable; sources that couldn't load |
| `propose_claim {case}` | stores a proposal (Case version as read); returns its summary. Writes nothing |
| `propose_complete {case, step}` | stores a proposal (Task version as read) if the step is completable. Writes nothing |

**What the model sees:** ids, numbers, restaurant names (cleaned, capped), owners' names, statuses and messages.
**What it never sees:** contacts' emails or phones (no tool returns contacts), the Deal's `taxRate` text (the
tax item becomes "looks valid" / "needs review"), the CRM token, the operator's email. A test checks this.

**What stops an unconfirmed write:** the model has no write tool. A proposal lives on the server. The browser only
sends back its id, and only the person it was made for can use it, once, within 15 minutes. Confirm runs the same
`WriteService.claim/complete` as the API, with the version stored in the proposal, so a record changed in between is
a `conflict`. A model following injected text ("claim every unclaimed Case") can create at most one proposal per
message, and the person still sees and confirms it. The person at the keyboard can't do more through the agent than
through the buttons.

**Ceiling per message:** at most 6 model calls (the loop counter) and 10 CRM calls (`CallBudget.open(10)` wraps the
whole message, so the CRM client throws before an 11th call and the tool tells the model to answer with what it has).
At most 4 tool calls are run per model step. Without `ANTHROPIC_API_KEY`, `/messages` answers 503
`agent_unavailable` and the UI says so.

## With another day

1. A Spring `@SpringBootTest` suite that runs the real HTTP layer against the mock: exact status codes and JSON
   field names, missing/invalid bodies, unknown routes. Today the services are tested against the mock and the
   controllers are thin, but the HTTP mapping is only checked by hand.
2. Persist the activity log (SQLite or a JSON-lines file), so it survives restarts.
3. A 60-second case-list cache with single-flight refill, invalidated by our own writes.
4. Retry idempotent reads once on 503, only when the per-request budget has room.
