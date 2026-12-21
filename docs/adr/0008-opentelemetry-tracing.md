# 8. OpenTelemetry tracing design

- Status: accepted
- Date: 2026-12-21

## Context

The `run` table answers "what happened in each run", but not "why didn't posting X reach the
assistant?" — that needs one trace from board fetch through change detection, the outbox, and
dispatch, continuing into the assistant's ingestion. The watcher is a short-lived job, and the
outbox deliberately breaks the trace in time: a row created in one run may be delivered in a
later run after an outage.

## Decision

- **Span hierarchy:** one root span per run (`watcher.run`) → one per target (`watcher.target`,
  attributes `board.platform`, `board.token`, `fetch.posting_count`, `fetch.complete`) → one per
  dispatch batch (`watcher.dispatch`, attribute `sink`). The assistant request carries W3C
  `traceparent`, and the assistant continues the trace.
- **Span events, not spans, per posting:** changes are events on the target span (`posting.key`,
  `change.type`, `event.id`, `sink`), keeping volume proportional to boards, not postings.
- **Span links across the outbox:** the creating run's `traceparent` is stored in
  `outbox.trace_context`; each dispatch batch span links to the trace contexts of the rows it
  delivers. A delayed delivery is therefore connected to the run that detected the change without
  pretending it happened inside that run's trace.
- **Port, not framework, in the core:** the application layer depends on a small `Tracer` port;
  the OpenTelemetry SDK lives in an adapter, so ArchUnit layering holds and tests use a no-op or
  in-memory exporter.
- **Export off by default:** OTLP/HTTP only when an endpoint is configured
  (`OTEL_EXPORTER_OTLP_ENDPOINT`); locally the `observability` Compose profile (Grafana/OTel
  all-in-one). No paid backend; the run table stays the source of truth.
- **Flush before exit:** the tracer bean is closed (force-flush + shutdown) when the Spring
  context closes, which `once` mode does before `System.exit` — otherwise the final run's spans
  would be lost. Covered by a test with an in-memory exporter.

## Consequences

- Trace and span ids appear in structured logs (`trace_id`, `span_id` MDC) alongside `run_id`.
- Metrics (Micrometer/OTLP) are Phase 3; this ADR covers tracing only.
- Link count per dispatch batch is capped by span limits (128); a batch of 100 rows from many
  runs could exceed it, in which case the oldest links are dropped — acceptable for debugging.
