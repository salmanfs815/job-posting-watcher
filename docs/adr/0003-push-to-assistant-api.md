# 3. Push to the assistant's API, not a shared database

- Status: accepted (implemented in Phase 2)
- Date: 2026-11-09

## Context

The AI Job Application Assistant needs every posting change to match postings to its users, and
the watcher needs the list of boards the assistant's users watch. Both services could read and
write one shared database, or talk through APIs.

## Decision

Each service owns its data. The watcher **pushes** changes to the assistant's
`POST /internal/postings:batch` endpoint (at most 100 events per request, idempotent on
`eventId`) and **pulls** targets from `GET /internal/watch-targets`. The contract lives in
`contracts/watcher-assistant.openapi.yaml` in both repositories and is checked by contract tests.

## Consequences

- Either service can change its schema, database or hosting without breaking the other; only the
  contract is shared.
- The outbox gives the push reliability (retries, no loss during assistant outages), and the
  assistant's idempotency makes at-least-once delivery safe.
- Service-to-service authentication is required (decided in a later ADR once the identity
  provider's support is verified).
- Slightly more code than a shared table, and changes reach the assistant on the watcher's
  schedule rather than instantly.
