# 9. Metrics with the OpenTelemetry SDK, exported once per run

- Status: accepted
- Date: 2026-12-25

## Context

The `run` table says what one run did. It does not show trends: which source is slow, which one
fails most, whether deliveries are backing up. Traces (ADR 0008) already use the OpenTelemetry
SDK and OTLP push.

The watcher normally lives for under a minute. Nothing can scrape it, and its counters start at
zero in every process. A counter that sends one sample per process and then restarts breaks
`rate()` and `increase()`, which need at least two samples of the same series.

## Decision

- **OpenTelemetry SDK, not Micrometer.** It is already here for tracing, so one library, one
  endpoint setting and one collector cover both signals.
- **Behind a port.** The use cases call a small `Metrics` port in the watcher's own terms;
  `OtelMetrics` implements it. With no OTLP endpoint the port is a no-op.
- **One export per run.** Every run gets a new meter provider, which is shut down (collect, export,
  close) when the run ends. Each series therefore carries exactly one sample per run, holding that
  run's own count, in `once` and in `scheduled` mode alike.
- **Queries use `sum_over_time`, never `rate` or `increase`.** Summing per-run samples gives an
  exact total over any range, histogram buckets included.
- **Low cardinality.** Attributes are the source, sink, outcome, change and status. Boards and
  postings stay in the traces and logs.

| Metric | Type | Attributes |
|---|---|---|
| `watcher.postings` | counter | `source`, `change` (created, updated, closed) |
| `watcher.target.failures` | counter | `source` |
| `watcher.outbox.events` | counter | `sink`, `outcome` (delivered, failed, retrying, suppressed) |
| `watcher.fetch.duration` | histogram, s | `source`, `outcome` (success, not_modified, failure) |
| `watcher.run.duration` | gauge, s | `status` |

## Alternatives considered

- **Micrometer.** The Spring default, but a second metrics API next to the OpenTelemetry SDK, with
  a push registry to configure and flush on its own.
- **A periodic reader plus a final flush.** The usual set-up for a long-lived service. Here the
  number of samples per run would depend on how long the run took, so totals would be wrong.
- **Delta temporality.** Describes per-run counts more directly, but Prometheus accepts it only
  behind a feature flag.
- **Querying the `run` table from Grafana.** No export needed, but it has no per-source, per-sink
  or latency figures.

## Consequences

- The dashboard (`docker/grafana/job-posting-watcher.json`) is local only. Export to a cloud
  backend stays off, and turning it on is a separate decision.
- Setting `OTEL_EXPORTER_OTLP_ENDPOINT` now turns on both traces and metrics.
- A process that dies at start-up sends no metrics; its `FAILED` row in the `run` table is the
  record.
- An unreachable collector delays the end of a run by up to 10 seconds and never fails it.
- Fetch duration includes retries and rate-limit waits: it is how long the run waited for a board,
  not the board's response time.
