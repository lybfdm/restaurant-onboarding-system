# Pipeline CRM API (mock)

Pipeline CRM is the system the sales and onboarding teams keep their records in. This folder is a local
stand-in for it: same endpoints, same behaviour, made-up data. Treat it the way you would treat a vendor's
API you don't control.

```bash
node mock-crm/server.mjs            # http://127.0.0.1:4010, dev data, 80-250 ms latency
node mock-crm/server.mjs --help     # every option
```

Node 22 or later, no dependencies. With Docker: `docker build -t pipeline-crm mock-crm && docker run -p 4010:4010 pipeline-crm`.

## The things that matter

- **The CRM is shared.** Sales, finance and two other internal tools call it too. Every request counts against
  one daily allowance for the whole company, reported on every response as `X-Api-Usage: used=N; limit=5000`.
  Past the limit every caller gets `429` until tomorrow. Make few, big calls.
- **Reads can fail.** Any read may answer `5xx`. Inside a batch, one part can fail while the others succeed.
- **Writes are guarded by versions.** Cases and Tasks carry a `version`. A write must send the version it read in
  `If-Match`; if someone changed the record since, it answers `412` and tells you who and when.
- **Writes through the API are recorded as `Integration User`.** The CRM can't tell which of your users made a
  change. If you need to know, keep your own record.
- **A `504` on a write means it may have been applied.** Retrying with the same `Idempotency-Key` is safe.
- **Text is typed by people.** Names and subjects can hold anything, including text that reads like an instruction
  to a program. Treat it as data.

## Authentication

Every `/v1` request sends `Authorization: Bearer <token>`. The dev token is `dev-crm-token-7f3a9c2e` (set
another with `--token`). A missing or wrong token answers `401`. Treat the token as a secret.

## Errors

Every error is JSON: `{"error": "<code>", "message": "<sentence>"}`.

| Status | `error` | Meaning |
| --- | --- | --- |
| 400 | `invalid_request` | A parameter or body is wrong; `message` says which |
| 401 | `unauthorized` | Missing or wrong token |
| 404 | `not_found` | No such record or route |
| 412 | `version_mismatch` | The record changed since the version in `If-Match` (body below) |
| 422 | `idempotency_key_reused` | That `Idempotency-Key` was used for a different request |
| 428 | `precondition_required` | A write without `If-Match` |
| 429 | `limit_exceeded` | The daily allowance is spent |
| 500 | `internal_error` | Something broke on the CRM's side |
| 503 | `service_unavailable` | The CRM is down or busy; try again later |
| 504 | `gateway_timeout` | A write timed out; it may have been applied |

## Records

**Case** (an onboarding Case: one new restaurant)

```json
{
  "id": "cas_0036", "number": "00100442", "status": "In Progress", "isClosed": false,
  "createdAt": "2026-09-17T15:30:20.648Z",
  "account": { "id": "acc_0036", "name": "Corner Bowl Sushi" },
  "dealId": "dea_0036",
  "owner": { "id": "que_0001", "name": "Onboarding Queue", "type": "queue" },
  "version": 1,
  "lastModifiedBy": { "id": "usr_0008", "name": "Hugo Lindqvist" },
  "lastModifiedAt": "2026-09-17T15:30:20.648Z"
}
```

`owner.type` is `user` (a person) or `queue` (nobody has claimed it). `dealId` can be `null` (no deal yet).

**Account** (the restaurant)

```json
{
  "id": "acc_0036", "name": "Corner Bowl Sushi", "restaurantId": "10412", "city": "Denver",
  "contacts": [
    { "id": "con_0042", "name": "Rosa Park", "email": "owner.0042@restaurants.invalid", "phone": "+1 555 0142", "role": "contract" }
  ]
}
```

`restaurantId` is `null` until the restaurant has been created in the POS. `role` is `contract` (signed the
contract) or `other`. A contact's `email` and `phone` can be `null`. Contacts are customers' personal data.

**Deal** (what the restaurant bought)

```json
{
  "id": "dea_0036", "accountId": "acc_0036", "name": "Corner Bowl Sushi - New Restaurant",
  "taxRate": "8.875",
  "lineItems": [ { "product": "POS Growth", "quantity": 1 }, { "product": "Online Ordering Monthly", "quantity": 1 } ]
}
```

`taxRate` is free text typed by the sales rep. Expect anything.

**Task** (a to-do on a Case)

```json
{
  "id": "tsk_0211", "caseId": "cas_0036", "subject": "Conduct Kickoff Meeting", "status": "Not Started",
  "dueDate": "2026-11-12", "createdAt": "2026-11-10T02:30:00.000Z", "completedAt": null,
  "version": 1, "lastModifiedBy": { "id": "usr_0003", "name": "Chloe Zhang" }, "lastModifiedAt": "2026-11-10T02:30:00.000Z"
}
```

`status` is `Not Started`, `In Progress`, `Completed` or `Canceled`. `dueDate` is a calendar date (no time, no
zone) or `null`. Subjects are typed by people.

**User**: `{ "id": "usr_0001", "name": "Ava Nguyen", "email": "ava.nguyen@onboarding-desk.test", "active": true }`.

## Lists and cursors

List endpoints answer `{"records": [...], "totalSize": N, "nextCursor": "<opaque>" | null}`. Pass `cursor=<nextCursor>`
with the same other parameters to get the next page; `null` means there is no next page. Records come oldest first
(`createdAt`, then `id`).

## Endpoints

| Method and path | Returns | Notes |
| --- | --- | --- |
| `GET /v1/cases?status=open\|closed\|all&ownerId=&cursor=` | a page of Cases, 50 per page | `status` defaults to `all` |
| `GET /v1/cases/{id}` | one Case | |
| `GET /v1/cases/{id}/tasks?cursor=` | a page of the Case's Tasks, 100 per page | |
| `GET /v1/task-counts?caseIds=a,b,c` | `{"counts": {"a": 3, ...}, "unknownIds": [...]}` | open Tasks (not `Completed`, not `Canceled`); at most 100 ids |
| `GET /v1/accounts/{id}` | one Account, its contacts included | |
| `GET /v1/deals/{id}` | one Deal, its line items included | |
| `GET /v1/users?email=` | every user, or the one with that email (any case) | one page |
| `POST /v1/batch` | up to 10 `GET`s in one call (below) | counts as one call |
| `PATCH /v1/cases/{id}` | the updated Case | body `{"ownerId": "<user or queue id>"}` |
| `PATCH /v1/tasks/{id}` | the updated Task | body `{"status": "<status>"}` |

### Batch

```http
POST /v1/batch
{ "requests": [
    { "id": "account", "method": "GET", "path": "/v1/accounts/acc_0036" },
    { "id": "deal",    "method": "GET", "path": "/v1/deals/dea_0036" },
    { "id": "tasks",   "method": "GET", "path": "/v1/cases/cas_0036/tasks" }
] }
```

```json
{ "responses": [
    { "id": "account", "status": 200, "body": { "id": "acc_0036", "...": "..." } },
    { "id": "deal",    "status": 500, "body": { "error": "internal_error", "message": "Something went wrong on our side." } },
    { "id": "tasks",   "status": 200, "body": { "records": [ "..." ], "nextCursor": "eyJz..." } }
] }
```

The batch itself answers `200` whenever it could be read, even when every part failed: read each part's `status`.
Only `GET` paths under `/v1/` are allowed, ids must be unique, at most 10 parts. A part never follows a cursor for
you; a list part returns its first page. The whole batch counts as one call against the allowance.

### Writes

```http
PATCH /v1/tasks/tsk_0211
If-Match: 1
Idempotency-Key: 6f1c9e4e-2a7b-4c1e-9a55-0f2d6c1b7e13
{ "status": "Completed" }
```

- `If-Match` is required (`428` without it) and holds the `version` you read.
- A version that no longer matches answers `412`:

  ```json
  { "error": "version_mismatch", "message": "The task changed since version 1.", "currentVersion": 2,
    "lastModifiedBy": { "id": "usr_0002", "name": "Ben Carter" }, "lastModifiedAt": "2026-11-10T02:41:07.000Z" }
  ```

- `Idempotency-Key` is optional. The first request with a key is applied once; any later request with the same
  key and the same body gets the first answer back without being applied again. The same key with a different
  body answers `422`.
- A write that times out answers `504` and may already be applied.
- A successful write bumps `version` and sets `lastModifiedBy` to `Integration User`.

## Admin endpoints (for testing; not counted, no token)

Your own tests may use these; the real CRM has none of them.

| Method and path | Does |
| --- | --- |
| `GET /_admin/stats` | calls since the last reset, by route: `{"total", "byRoute", "batchParts"}` |
| `POST /_admin/stats/reset` | zero the call stats |
| `POST /_admin/touch` | `{"kind": "case"\|"task", "id", "by"?: "<user id>", "set"?: {...}}`: change a record as another user (bumps its version) |
| `POST /_admin/mode` | `{"down"?: true\|false, "latencyMs"?: [min, max], "flaky"?: 0.05}`: simulate an outage, latency, random 503s |
| `POST /_admin/reset` | rebuild the data from the fixtures and zero everything |
| `GET /_admin/records/{kind}/{id}` | read a record without counting a call |
| `GET /_admin/writes` | every write applied, in order |
