# Design

Copy this file to `DESIGN.md` and fill it in: one or two pages. Bullet points, a table and a sketch are fine. We
read it before the call, and the call starts from it.

## How a request flows

From the browser to the CRM and back, for the case page: which module does what, and where the checklist rules
live.

## CRM calls per endpoint

One row per endpoint of yours: the CRM calls it makes, in order, and how many that is against the budget.

## Failures and conflicts

What happens when one source fails, when the CRM is down, when someone else changed the record, and when a write
times out. What your activity log records in each case.

## The agent

The tools the model can call and what each returns. What the model sees, and what it never sees. What stops a
write the person didn't confirm. What one message can cost at most, and what enforces it.

## With another day

What you would change or add first, and why.
