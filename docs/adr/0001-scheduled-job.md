# 1. Scheduled job, not an always-on service

- Status: accepted
- Date: 2026-11-09

## Context

The watcher does a few minutes of work every few hours: fetch a handful of boards, write some
rows, send a digest. Hosting must cost $0 (Azure Container Apps consumption plan, inside the free
monthly grant shared with the assistant's backend). Nothing calls the watcher; it only calls out.

## Decision

Package the watcher as a non-web Spring Boot application that performs **one run and exits**
(`watcher.mode=once`, the default), and let an external scheduler start it: an Azure Container
Apps **job** with a cron trigger in the cloud, or `docker compose run` / cron locally.

For people who self-host without a scheduler, `watcher.mode=scheduled` keeps the process up and
runs on an in-process cron. Both modes call the same `RunWatcher` use case.

## Consequences

- Billing is per execution: a job that runs ~1 minute every 3 hours uses a tiny fraction of the
  free grant, whereas an always-on replica would use it continuously.
- No HTTP server, no health endpoint, no idle memory. Start-up time matters a little more, and
  JVM start-up of a few seconds is acceptable at this frequency.
- A short-lived process cannot be scraped for metrics and must flush telemetry before exiting
  (handled in Phase 2 with OTLP push).
- Overlap is possible if a run outlasts the schedule or someone triggers one by hand; a Postgres
  advisory lock makes the second run exit cleanly.
- The exit code carries the outcome: `0` for succeeded or partial runs, `1` for failed runs, so
  the scheduler's retry and alerting see real failures only.
