# Notes

## How to run it

See [README.md](README.md): `./start-backend.sh` (Java 21 + Maven), `cd frontend && npm install && npm run dev`, and
`cd backend && ./mvnw test`.

## What I built, and what I didn't

Works end to end:
- every endpoint in `openapi.yaml`, within the call budgets; the eight checklist items with partial failures;
  claim and complete with version checks, `already_claimed`, `no_task`, outages, and a 504 settled with the same
  Idempotency-Key; the activity log.
- UI: case list (unclaimed first, search by name or number, all/mine, sort by age/owner/open tasks), case page
  (status icon + word + colour, overdue days, Claim/Complete, Retry for a failed source, "changed by X at T" + Reload),
  activity page (filterable by Case), loading/empty/error states, works at 375 px.
- Agent: four tools, server-side proposals with Confirm/Cancel, conversation history sent from the UI, ceilings
  enforced in code, scripted-model tests.

Not done / half done:
- No Spring-level HTTP test. Services, rules and the agent are tested, against the mock too. The controllers are
  thin. TODO: after the first run, check the contract by hand with curl (see the README's commands).
- Activity log is in memory (lost on restart).
- No case-list cache; no automatic retry of failed reads.
- No second UI language.

## Ambiguities

| Question | My reading |
| --- | --- |
| Is "already claimed by me" / "already completed" logged? | No: nothing was attempted. Every attempt that reaches the record is logged, failures included (`conflict`, `already_claimed`, `no_task`, `crm_unavailable`, `write_unconfirmed`). |
| Is `already_claimed` checked before the version? | Yes. If another person owns it, that's what the person needs to hear, whatever the version. |
| Order of checks on writes | 400 bad step key → 403 operator → 400 version → 404 Case → state → version → write. |
| Completing `online_ordering` when the restaurant didn't buy it | 400 `not_completable` ("doesn't apply"), same as a step with no Task. |
| Tax rate `"8.875 %"` (space before %) | Not a plain number after removing the `%` → WARN. Only one trailing `%` and the outer spaces are ignored. |
| `.5` / `8.` | `.5` is a decimal (50% → WARN); `8.` is not. |
| Tax message | "Tax rate 8.875%" (derived number) in the API/UI; the raw text appears nowhere; the agent gets only the verdict. |
| A Case with no account | Account items UNKNOWN, not listed in `unavailable` (nothing failed). |
| Task-count read fails on the list | 503: a list with wrong counts would mislead. |
| Writes need ownership? | No: any active CRM user may complete a step, as in the CRM. |
| `APP_NOW` | The clock starts at it and moves forward, like the mock's `--now`. |

## The agent

- Model: Anthropic `claude-haiku-4-5` by default (`AGENT_MODEL`): small, fast, good at tool use, and the brief says a
  small model is enough. Called over plain HTTP, with no SDK.
- TODO (fill in after trying it with your key): the requests you tried, what it got wrong, and what you changed.
  Suggested set: the four examples in the brief, "What is blocking Lucky Leaf Tea House?" (the name with the
  injection), "Change the tax rate on 00100442 to 9%", "Claim it" after a question, and a name that matches two
  restaurants ("Sushi").
- I would not trust it yet with: several actions from one message, or anything without the confirm step.

## How I used AI

TODO: write this in your own words. Be specific about what you read and checked yourself: the reviewers will ask
you to change the code live.

## Time

TODO.
