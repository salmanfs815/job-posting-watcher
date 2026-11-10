# 2. Transactional outbox, not a message broker

- Status: accepted
- Date: 2026-11-09

## Context

A detected change must reach every sink (the email digest now, the assistant's API in Phase 2)
even if a sink is down, the process crashes mid-run, or the run is retried. Writing the posting
and then calling a sink is a dual write: a crash between the two loses the event or sends it
without the state that justifies it.

There is one producer, low volume (tens to hundreds of events a run), and a $0 budget.

## Decision

Use a **transactional outbox** in the same Postgres database:

- The posting upsert and one `outbox` row per interested sink are written in **one
  transaction**. Rollback leaves neither.
- A dispatcher claims due rows per sink with `SELECT … FOR UPDATE SKIP LOCKED`, delivers them,
  and records the result in the same transaction that holds the row locks.
- Transient failures reschedule the row (`next_attempt_at = now + min(base × 2^attempts, cap)`
  plus jitter); permanent failures and exhausted rows become `FAILED` and stay visible.
- Each row carries a unique `event_id`, so receivers can de-duplicate. Delivery is
  at-least-once.
- The payload is stored in the exact shape of the shared watcher/assistant contract, so a row can
  be sent as is.

## Alternatives considered

- **Message broker (Azure Service Bus, Kafka, RabbitMQ).** Durable and scalable, but it adds a
  paid or self-hosted component, and publishing to it from the run is still a dual write unless
  an outbox feeds it anyway.
- **Call sinks directly during ingestion.** Simplest, but loses events whenever a sink is down
  and couples ingestion latency to sink latency.

## Consequences

- No extra infrastructure; an assistant outage loses nothing: rows stay `PENDING` and the next
  run delivers them.
- Delivery waits for the next run (up to the schedule interval). Fine for job postings.
- Adding a broker later is a one-sink change: a `Sink` that publishes to it, fed by this outbox.
- The outbox table needs pruning (`delivered` rows after 14 days) to stay inside Neon's free
  storage.
