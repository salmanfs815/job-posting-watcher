# 4. Postgres on Neon, not Cosmos DB

- Status: accepted
- Date: 2026-11-09

## Context

The watcher needs durable state between runs: known postings and their content hashes, the
outbox, run records and per-board health. The design relies on relational features: a unique
constraint for idempotent upserts, multi-row transactions spanning postings and outbox rows,
`FOR UPDATE SKIP LOCKED`, and advisory locks. Hosting must cost $0.

## Decision

Use **PostgreSQL**, hosted on **Neon Free** in the cloud (at the time of writing: 100 CU-hours
and 1 GB storage per project per month, scale-to-zero) and in a container locally. Schema changes
go through Flyway migrations.

## Alternatives considered

- **Azure Cosmos DB (free tier).** Free within limits, but the transactional outbox, `SKIP
  LOCKED` claiming and advisory locks would all have to be re-invented with partition-scoped
  transactions, change feed and leases.
- **Azure Database for PostgreSQL.** The same engine, but not free beyond a trial.
- **SQLite on a volume.** Free, but a scheduled job's storage is ephemeral and concurrent-run
  protection would be weaker.

## Consequences

- Every reliability mechanism is a few lines of standard SQL, tested against the real engine
  with Testcontainers.
- Neon scales to zero, so the first query of a run may take a moment while the compute wakes.
- The run lock is a **session-level** advisory lock: the watcher must use Neon's direct endpoint,
  not the pooled (transaction-mode PgBouncer) one.
- Storage is kept well under 1 GB by retention: closed postings after 90 days, delivered outbox
  rows after 14 days, runs after 90 days.
