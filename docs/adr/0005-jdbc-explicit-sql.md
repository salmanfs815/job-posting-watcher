# 5. JDBC with explicit SQL, not JPA

- Status: accepted
- Date: 2026-11-09

## Context

Persistence is a handful of statements whose exact behaviour matters: an idempotent
`INSERT … ON CONFLICT DO UPDATE` that also reopens closed postings, `FOR UPDATE SKIP LOCKED`
claiming, set-based retention deletes, and `jsonb` payloads.

## Decision

Use Spring's `JdbcClient` with explicit SQL in the `persistence/postgres` adapter. No JPA or
Hibernate (an ArchUnit rule enforces this). Domain objects are immutable records mapped by hand.

## Consequences

- The SQL that runs is the SQL in the code: easy to review, explain and tune, and nothing hidden
  such as dirty checking, lazy loading or flush ordering.
- Upserts, locking clauses and JSON columns need no workarounds.
- Mapping code is written by hand (a few rows per table), and schema and mapping must be kept in
  step; integration tests against real Postgres catch drift.
- Start-up is lighter without an ORM, which suits a short-lived job.
