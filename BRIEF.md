# Onboarding Desk: fullstack take-home

Thanks for spending a weekend with us. This exercise is a small version of what our team builds every week:
an internal tool on top of a shared CRM we don't control. Please read the whole brief and `mock-crm/API.md`
before you start; the details matter.

- **Time:** plan on about **8 hours, working with an AI coding tool**. We grade the core first. If you run out of
  time, stop and tell us in `NOTES.md` what you would do next; an honest, working core beats a sprawling
  unfinished one.
- **Deadline:** 7 calendar days from when you received it.
- **Stack:** anything you are fluent in, backend and frontend. We work in Java 21 / Spring Boot and Vue 3, but we
  don't grade the choice.
- **AI tools:** expected. We build with them every day, and the 8 hours assume you do too. Tell us in `NOTES.md`
  which ones you used, for what, and what you checked or changed by hand. In the follow-up call you will walk us
  through your code and change it live, with your own tools, so make sure you understand everything you send us.
- **Questions:** email xin.chen@chowbus.com; we answer within one working day, and every answer goes into the
  shared FAQ linked in our email, so each candidate reads the same ones. If something in the brief is ambiguous,
  pick a reading, write it down in `NOTES.md`, and keep going. That is part of the exercise.

## The story

A restaurant platform signs new restaurants every day. Each new restaurant becomes an onboarding **Case** in the
company CRM ("Pipeline CRM"), with its **Account** (the restaurant), its **Deal** (what it bought) and **Tasks**
(to-dos). New Cases sit in the "Onboarding Queue" until an onboarding specialist claims one. The specialist then
works through a checklist until the restaurant is ready to go live.

Today they do this in the CRM's own screens, which show raw records and no checklist. Build them **Onboarding
Desk**: a backend that reads and writes the CRM, a UI on top of it, and an agent inside it that takes requests in
plain language.

`mock-crm/` is a local copy of the CRM with made-up data. Run it with `node mock-crm/server.mjs` (Node 22+, no
dependencies) and read `mock-crm/API.md`.

## What to build

### 1. A backend that serves the contract in `openapi.yaml`

We test your backend with an automated suite, so it must serve **exactly** the contract in `openapi.yaml`
(paths, status codes, field names). In short:

| Endpoint | Does |
| --- | --- |
| `GET /api/health` | `200` without calling the CRM |
| `GET /api/users` | the CRM's active users (for the UI's "who am I" picker) |
| `GET /api/cases?scope=all\|mine` | every **open** Case: number, restaurant name, owner (or unclaimed), age in days, open task count |
| `GET /api/cases/{id}` | one Case with its checklist (below) |
| `POST /api/cases/{id}/claim` | the operator claims the Case |
| `POST /api/cases/{id}/steps/{key}/complete` | the operator completes the Task behind a checklist step |
| `GET /api/activity?caseId=&page=&size=` | your app's own record of every write it attempted |

**Configuration.** Your backend reads these environment variables:

| Variable | Meaning |
| --- | --- |
| `PORT` | the port to listen on |
| `CRM_BASE_URL` | e.g. `http://127.0.0.1:4010` |
| `CRM_TOKEN` | the CRM bearer token (a secret) |
| `APP_NOW` | optional ISO instant, e.g. `2026-11-10T03:00:00Z`; when set, your app uses it as "now" everywhere |

**How we start it.** We run your start command as it is, with those variables set and the machine's time zone
set to UTC, so don't take "today" from the machine. `PORT` and the CRM's port differ on every run, and the CRM
listens on the host's `127.0.0.1`. The command must stay in the foreground until we stop it (`docker compose up`,
not `up -d`). If it starts a container, say so in your README: we then set `CRM_BASE_URL` to
`http://host.docker.internal:<port>`; pass the four variables into the container and publish `$PORT`.

**Who is acting.** There is no login. The UI lets the person pick who they are from `GET /api/users`, and every
request carries that person's email in the `X-Operator-Email` header. Writes, and `scope=mine`, need it to be an
active CRM user (else `403`).

**Your own storage** is up to you (SQLite, a file, Postgres, memory). You only need it for the activity log.

### 2. The checklist

`GET /api/cases/{id}` returns eight items, in this order. Each has a `status`: `OK`, `TODO`, `WARN`, `FAIL`,
`UNKNOWN` (we couldn't read the data it needs) or `N/A` (doesn't apply to this restaurant), and a short `message`
for a person.

The checklist needs the Case's Account, Deal and Tasks. If one of those can't be read, only the items that need
it are `UNKNOWN`, the rest are still computed, the response is still `200`, and `unavailable` names the source
that failed (`account`, `deal` or `tasks`).

**Finding a step's Task:** among the Case's Tasks whose subject matches (ignoring case and spaces at either
end), leave out `Canceled` ones and use the **newest** by `createdAt`. "Open" means `Not Started` or `In Progress`.

| # | `key` | Rule |
| --- | --- | --- |
| 1 | `claimed` | `OK` when the owner is a person; `TODO` when it is a queue |
| 2 | `restaurant_linked` | `OK` when the Account has a `restaurantId`; `TODO` "Restaurant not created yet" when it has none (this is normal for a new Case, not an error) |
| 3 | `owner_contact` | `OK` when the Account has a `contract` contact with an email; `WARN` when it has contract contacts but none with an email; `FAIL` when it has none |
| 4 | `tax_rate` | Parse the Deal's `taxRate` text: ignore spaces at either end and one trailing `%`; it must then be a plain decimal number. A number above 0 and below 1 is a fraction (`0.08875` means 8.875%). `OK` when the percent is from 2 to 15, with the percent in the message; `WARN` "needs review" for anything else, including text that isn't a number. `TODO` when the Case has no Deal. Never fails the request. |
| 5 | `equipment_ordered` | Task "Order Equipment" or "Order Equipment - 3PL" (either; the newest of both): `OK` when `Completed`; `TODO` when open or when there is no such Task |
| 6 | `kickoff_held` | Task "Conduct Kickoff Meeting": `OK` when `Completed`; `WARN` when open and its `dueDate` is before today, with `overdueDays`; otherwise `TODO`. **"Today" is the calendar date in America/Chicago**, where the team works |
| 7 | `online_ordering` | `N/A` unless the Deal has a line item whose product starts with "Online Ordering" (and `N/A` when there is no Deal). When it applies, Task "Set Up Online Ordering": `OK` when `Completed`, otherwise `TODO` |
| 8 | `ready` | `TODO` when any item above is `TODO`, `WARN` or `FAIL`; else `UNKNOWN` when any is `UNKNOWN`; else `OK` |

Steps 5, 6 and 7 are backed by a Task, so an operator can complete them from the UI. Their items carry the Task
(`id`, `version`, `status`) and `completable: true` when the step applies and its Task exists and is open.

"Age in days" on the list is the number of calendar days in America/Chicago from the day the Case was created to
today.

### 3. Writes

- **Claim:** `POST /api/cases/{id}/claim` with `{"version": <the Case version the UI showed>}` sets the owner to
  the operator. If the operator already owns it, it's a `200` with nothing written. If another **person** owns it,
  `409 already_claimed`.
- **Complete:** `POST /api/cases/{id}/steps/{key}/complete` with `{"version": <the Task version the UI showed>}`
  sets that step's Task to `Completed`. Already completed: `200`, nothing written.
- **Never overwrite a change you didn't see.** If the Case or Task changed since the version the UI showed, answer
  `409 conflict` with `changedBy` (a name) and `changedAt`, and change nothing. The UI should say who changed it and
  offer to reload.
- **Record every write you attempt** in your activity log: who (the operator's email), when, which Case, the
  action (`claim` or `complete:<key>`), what it was before and after, and whether it succeeded. Failed attempts
  too: a conflict, a CRM error, a timeout, and a claim or completion that the CRM being down stopped before the
  write itself. `GET /api/activity` lists them newest first.
- **Be honest about outcomes.** A CRM `504` means the write may or may not have landed (see `API.md`).

### 4. A UI

Any framework, or none. Two pages, something a specialist could use all day:

- **Case list:** unclaimed Cases first, search by restaurant name or Case number, "mine" and "all".
- **Case page:** the checklist with every status visually distinct (not by colour alone), the overdue days, the
  restaurant, owner and age; **Claim** and **Complete** buttons; a source that failed says it couldn't be loaded
  and offers **Retry** (never shows it as "no data"); a conflict says "changed by X at T" with **Reload**.
- **The agent's box** (section 5), on the case list: the request, the answer, and what the agent proposes with
  **Confirm** and **Cancel**. It shows when the agent is working, when it is unavailable, and when a confirm hits
  a conflict.
- Loading, empty and error states on both; usable at laptop width and at phone width (375 px).

We look at the UI you built, not at how much of it there is: two solid pages beat four thin ones.

### 5. An agent

A box where the specialist types what they want in plain language, and an agent behind it that finds, answers and
acts. For example:

- "Which unclaimed Case is the oldest?"
- "What is blocking 00100442?"
- "Claim the oldest unclaimed Case."
- "The kickoff is done for Corner Bowl Sushi."

Use any model from any provider, with your own key. A small model is enough. The rules:

- **It works through your own backend.** The agent reads and acts through the same code as your API: the same
  checklist rules, the same version checks, the same activity log. No second copy of a rule.
- **Nothing is written until the person confirms it.** For a claim or a completion the agent shows what it is
  about to do ("Claim Case 00100442, Corner Bowl Sushi?"), and the write happens only when the person presses
  **Confirm**. Your server enforces this, not your prompt: nothing a model says can write by itself. The confirm
  carries the version the proposal was made from, so a record someone changed in between is a `conflict`, as it
  is everywhere else.
- **The model is not trusted.** Names and subjects in the CRM are typed by people and can read like instructions,
  and so can what the specialist types. Whatever the model is told, it can do no more than the person at the
  keyboard could do and confirms.
- **It asks when it isn't sure, and says what it can't do.** When two restaurants match, it asks which one. Asked
  to change a tax rate or close a Case, it says it can't.
- **One message has a ceiling:** at most 10 CRM calls and 6 calls to the model, however the model behaves.
- **Customers' personal data stays out of the model, too:** never send it a contact's email or phone, the Deal's
  `taxRate` text or the CRM token.
- **Without a model the app still works.** Our suite runs your backend with no model key: everything else must
  work, and the box says the agent is unavailable. Read the key from the environment, never commit one, and name
  the variables in your README.
- **Test it without a model.** Put a scripted stand-in where the model goes and test the loop, the confirm step
  and the ceiling.

The agent's own endpoints are yours to design; describe them in `DESIGN.md`.

## Rules that apply everywhere

- **The CRM is shared and every call counts.** Our suite counts your calls. Stay within these per request
  (caching across requests is allowed but not required):

  | Your endpoint | CRM calls at most |
  | --- | --- |
  | `GET /api/users` | 1 |
  | `GET /api/cases` | the number of pages of Cases + 1 per 100 Cases + 1 |
  | `GET /api/cases/{id}` | 2, plus 1 per extra page of Tasks |
  | `POST …/claim` | 3 |
  | `POST …/steps/{key}/complete` | 3, plus 1 per extra page of Tasks |

  `POST /v1/batch` is one call however many reads it holds: it is how these fit. Looking up the operator may be
  cached for a minute.

- **Customers' personal data stays out of your logs:** never log a contact's email or phone, the Deal's
  `taxRate` text, or the CRM token. Log what helps someone debug: ids, statuses, counts.
- **When the CRM is down,** your API answers `503` with a JSON error a person can read; never a stack trace.
- **The rules should be testable without the CRM.** We'd like to see tests for them, edge cases included, and at
  least one test that runs against the mock. In any stack a test can start it as a process
  (`node mock-crm/server.mjs --port 4011 --latency 0`) and call `POST /_admin/reset` between cases.
- **We run your backend against a different dataset with the same shapes.** Don't rely on any id, name or count in
  the dev data. It is bigger than the dev data: more than 100 open Cases, and a Case with more than 200 Tasks.

## Stretch (only once the core works; never required)

- After a `504` on a write, find out what happened and report it truthfully, without completing anything twice.
- Retry reads that failed with `503`, without retrying anything that isn't safe to retry.
- Cache the case list for 60 seconds without two requests both refilling it at once.
- Sort the case list by age, owner and open tasks.
- An activity page in the UI, optionally filtered to one Case (the `/api/activity` endpoint itself is core).
- A second UI language.
- The agent remembers the conversation ("claim it" after a question), or streams its answer.

## What to send us

A private GitHub repository shared with the reviewers we name in the email, **with your commit history**, holding:

- your code and tests;
- `README.md`: **one command that starts the backend** with the four variables above, how to start the UI if it is
  separate, how to run the tests, and the variables your agent needs (provider, model, key). We run that command
  on macOS with the mock on the host. Docker is fine if the command handles it;
- `DESIGN.md`, from `DESIGN.template.md`: one or two pages on how it works. Our call starts from it;
- `NOTES.md`, from `NOTES.template.md`.

When it is ready, email the repository's link to xin.chen@chowbus.com.

## How we evaluate

1. Our suite runs your backend against the mock with the grading data: the checklist on a set of Cases, the call
   budgets, conflicts, the activity log, an outage, and your logs. The suite doesn't test the agent. An engineer
   reads your design doc, notes, code and tests and tries your UI and your agent to prepare the call.
2. If that goes well, a 90-minute call with two engineers, sharing your screen in your own code with your own tools:
   you walk us through it from your `DESIGN.md` and show us the agent at work (have your model key ready), adapt it
   to a change in the CRM's API, talk through a few of the decisions in your `NOTES.md`, and review a short pull
   request with us.
3. We decide after the call. We look at correctness, how you treat the CRM, code design, tests, the UI's states, the
   agent and what keeps it safe, how clearly you communicate, and your judgment, including how you used AI. A coding
   agent can produce a working core; what we hire for is that you understand it, can change it, and can tell when
   it is wrong.

We never use your code for anything but this evaluation.
