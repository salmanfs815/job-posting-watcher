# job-posting-watcher

Watches company job boards and tells you, once, about every new posting that fits what you are
looking for.

Many companies publish their careers pages through applicant tracking systems (Greenhouse, Lever,
Ashby) that expose public JSON job-board APIs. The watcher polls those boards on a schedule,
works out which postings are new, changed or closed since the last run, and delivers them
reliably: one email digest per run filtered by your keywords and locations. In integrated
mode it also feeds every change to the
[AI Job Application Assistant](https://github.com/salmanfs815/ai-job-app-assist), which matches
postings to each of its users.

**Who it is for:** job seekers who are tired of checking twenty careers pages by hand, and
engineers who want a compact, tested example of enterprise integration patterns in plain Java
and Spring Boot: idempotency, partial-failure isolation, retries with backoff, circuit breakers
and the transactional outbox.

**See it work:** [a two-minute demo](docs/demo.md) that breaks the mail server and loses nothing.

![A digest email listing five new postings at two companies](docs/images/digest.png)

*One digest, shown in the local mail catcher. The companies and postings are made up.*

---

## How it works

```mermaid
flowchart LR
  W[watchlist.yml<br/>boards + criteria] --> R
  subgraph R[One run]
    F[Fetch each board] --> D[Compare with<br/>what we saw last time]
    D --> S[(Save changes and<br/>'to send' notes together)]
    S --> E[Send pending notes]
  end
  U[Assistant users'<br/>watched boards] -. integrated mode .-> F
  GH[Greenhouse] --> F
  LV[Lever] --> F
  AB[Ashby] --> F
  E --> M[Digest email]
  E -. integrated mode .-> A[AI Job Application<br/>Assistant]
```

In plain language, every run:

1. **Reads the watchlist**: which company boards to watch and what you are looking for.
2. **Fetches each board, one at a time, politely.** If a board is down or slow, the watcher
   retries a few times, then gives up on that board *for this run only* and carries on with the
   others.
3. **Compares** the postings with what it saw before: new ones are *created*, edited ones are
   *updated*, and ones that disappeared from a board that was read completely are *closed*.
4. **Saves the changes and a "to send" note for each in the same database transaction.** Either
   both are saved or neither is, so a change can never be recorded without also being queued for
   delivery.
5. **Sends the pending notes.** All new postings that match your criteria go into a single email.
   If the mail server is down, the notes simply stay pending and go out with the next run.
6. **Tidies up** old data and records a summary of the run.

---

## For engineers

### Quick start

Requires Docker. The commands work in PowerShell and in bash:

```bash
git clone https://github.com/salmanfs815/job-posting-watcher.git
cd job-posting-watcher
cp watchlist.example.yml watchlist.yml
docker compose up --build -d
```

Then open <http://localhost:8025> (Mailpit) to read the digest. Run again with
`docker compose run --rm watcher`: nothing new is sent. `docker compose down -v` removes everything,
the local database included.

| Also try | Command |
|---|---|
| Traces and a dashboard at <http://localhost:3000> | `docker compose --profile observability up --build -d otel-lgtm mailpit watcher-otel` |
| Integrated mode against a stub of the assistant (after `docker compose down -v`, because only new postings are pushed) | `docker compose --profile assistant-stub up --build -d assistant-stub watcher-assistant-stub` |

![The local Grafana dashboard after a handful of runs](docs/images/dashboard.png)

*Eight local runs against stub boards: one board failed once, and one mail outage was retried.*

To build and test without Docker Compose (Java 21; Docker is still needed for Testcontainers), run
`./mvnw verify`, or `.\mvnw.cmd verify` in PowerShell.

### Stack

Java 21 · Spring Boot 4.2 (Spring Framework 7, Jackson 3), non-web · `RestClient` on the JDK
HTTP client · Resilience4j · Spring JDBC `JdbcClient` + Flyway on PostgreSQL 17 · Spring Mail +
Thymeleaf · OpenTelemetry SDK · JUnit 6, Testcontainers 2, WireMock, GreenMail, ArchUnit · Spotless, JaCoCo.

### Configuration reference

Configuration lives in [`application.yml`](src/main/resources/application.yml) (validated at
start-up; an invalid value stops the process with a message saying what to fix) and in the
watchlist file. Every property can be overridden by an environment variable;
[`.env.example`](.env.example) lists all of them with defaults.

| Property | Default | Meaning |
|---|---|---|
| `watcher.mode` | `once` | `once`: one run, then exit (for an external scheduler). `scheduled`: stay up and run on `watcher.schedule.cron`. |
| `watcher.watchlist-path` | `watchlist.yml` | The standalone watchlist ([format](watchlist.example.yml)). |
| `watcher.targets.source` | `yaml` | Where boards come from: the watchlist, or `assistant` (the union of boards its users watch). |
| `watcher.schedule.cron` | `0 0 */3 * * *` | Scheduled mode: every 3 hours. |
| `watcher.http.*` | see `.env.example` | Timeouts, retries, per-host rate limit and circuit breaker for job-board calls. |
| `watcher.dispatch.*` | 30s base, 1h cap, 8 attempts | Outbox delivery backoff. |
| `watcher.retention.*` | 90d / 14d / 90d | Closed postings / delivered outbox rows / runs. |
| `watcher.sinks.email.*` | from the watchlist | Recipient, sender, subject prefix, and `digest-cap` (default 10 most recent; older pending postings are suppressed with the reason recorded, and the digest notes the count). |
| `watcher.assistant.*` | unset | Assistant base URL and HMAC secret for integrated mode (secret via environment only). |
| `watcher.telemetry.otlp-endpoint` | unset (off) | OTLP/HTTP export of traces and metrics; locally the `observability` Compose profile. |
| `spring.datasource.*` | local Postgres | Use a **direct** (non-pooled) Neon endpoint in the cloud. |
| `spring.mail.*` | unset | SMTP server. Any server works; Gmail with an app password works. |

Watchlist matching rules (see [`MatchCriteria`](src/main/java/ca/salmanfs/watcher/domain/MatchCriteria.java)):
include keywords match whole words in the title (or the description unless `titleOnly`);
exclude keywords match whole words in the title only; locations match if any posting location
contains any configured location, ignoring case and punctuation; `remote` filters on the
normalized workplace type. Only *new* matching postings are emailed.

### Architecture

Ports and adapters, enforced by [ArchUnit](src/test/java/ca/salmanfs/watcher/ArchitectureTest.java):
`domain` depends on nothing, `application` only on `domain`, and adapters never on each other.

```mermaid
flowchart TB
  subgraph domain[domain: no framework, no I/O]
    P[Posting, PostingKey, ContentHash]
    CD[ChangeDetector]
    MC[MatchCriteria]
    BP[BackoffPolicy, RetentionPolicy, Run]
  end
  subgraph application[application: use cases + ports]
    RW[RunWatcher] --> IT[IngestTarget]
    RW --> DO[DispatchOutbox]
    RW --> PD[PruneData]
    ports{{CompanyBoardClient · WatchTargetSource · PostingRepository<br/>WatchTargetStateRepository · OutboxRepository · RunRepository<br/>Sink · RunLock · UnitOfWork · Clock · Tracer · Metrics}}
  end
  subgraph adapters
    SRC[sources: greenhouse · lever · ashby]
    TGT[targets: yaml · assistant]
    PER[persistence: postgres JDBC]
    SNK[sinks: email · assistant]
    TEL[telemetry: OpenTelemetry]
  end
  config[config: Spring wiring + validated properties] --> application
  config --> adapters
  application --> domain
  adapters -. implement .-> ports
```

**One run:**

```mermaid
sequenceDiagram
  participant R as RunWatcher
  participant L as Advisory lock
  participant S as WatchTargetSource
  participant C as Board client
  participant DB as Postgres
  participant D as DispatchOutbox
  participant K as Sink (email, assistant)
  R->>L: pg_try_advisory_lock
  alt another run holds it
    L-->>R: false → exit cleanly
  end
  R->>DB: insert run (RUNNING)
  R->>S: load boards
  loop each board, isolated
    R->>C: fetch, "changed since?" (rate limit → breaker → retry)
    alt not modified (304)
      C-->>R: not modified
      R->>DB: mark the open postings as seen
    else full answer
      C-->>R: postings, complete?
      R->>DB: one transaction: read known postings,<br/>upsert and close, insert outbox rows
    end
  end
  R->>D: dispatch
  loop each sink, batch by batch
    D->>DB: begin, SELECT … FOR UPDATE SKIP LOCKED
    D->>K: deliver batch
    K-->>D: per-row result
    D->>DB: mark DELIVERED / retry later / FAILED, commit
  end
  R->>DB: prune, update run (SUCCEEDED / PARTIAL / FAILED)
  R->>L: unlock
```

**Outbox row lifecycle:**

```mermaid
stateDiagram-v2
  [*] --> PENDING: written with the posting change
  PENDING --> DELIVERED: sink accepted (or reported duplicate)
  PENDING --> PENDING: transient failure<br/>next_attempt_at = now + min(base·2^n, cap) + jitter
  PENDING --> FAILED: rejected, or attempts ≥ max
  DELIVERED --> [*]: pruned after 14 days
  FAILED --> [*]: kept for inspection
```

**Data model:**

```mermaid
erDiagram
  posting {
    text key PK "platform:token:externalId"
    text target_key "platform:token (indexed)"
    text title
    jsonb locations
    text remote
    text content_hash "SHA-256 of material fields"
    timestamptz first_seen_at
    timestamptz last_seen_at
    timestamptz closed_at "null while open"
  }
  watch_target_state {
    text target_key PK
    timestamptz last_success_at
    timestamptz last_failure_at
    int consecutive_failures
    text last_etag
    timestamptz last_full_fetch_at "null: do not send the ETag"
  }
  outbox {
    bigint id PK
    uuid event_id UK "idempotency key"
    text sink
    text event_type
    jsonb payload "contract-shaped event"
    text status "PENDING | DELIVERED | FAILED"
    int attempts
    timestamptz next_attempt_at
    text trace_context "traceparent of creating run"
  }
  run {
    uuid id PK
    timestamptz started_at
    text mode
    int targets_failed
    int postings_created
    int outbox_delivered
    text exit_status
    text error "start-up failures only"
  }
  watch_target_state ||--o{ posting : "target_key"
  posting ||--o{ outbox : "payload.posting.key"
```

### Reliability design

- **Idempotency.** Each outbox row has a unique `event_id`; receivers de-duplicate on it. Change
  detection compares a content hash over the fields a job seeker cares about, so a board that
  bumps `updated_at` without changing anything visible produces no event, and a second run with
  no changes sends nothing.
- **Partial-failure isolation.** Each board is fetched and saved on its own. A failure (after
  retries) is recorded in `watch_target_state`, the run is marked `PARTIAL`, and the other boards
  are unaffected. Closure detection is skipped for a board whose fetch failed or was incomplete
  ([ADR 0006](docs/adr/0006-closure-detection-on-complete-fetches.md)).
- **Retries with backoff.** Board requests: exponential backoff with jitter on timeouts,
  connection errors, 5xx and 429, waiting at least as long as `Retry-After` asks (up to a limit,
  beyond which the board fails for this run instead of blocking it). Deliveries:
  `next_attempt_at = now + min(base × 2^attempts, cap) + jitter`, then `FAILED` after 8 attempts.
- **Circuit breakers** per job-board host stop calling a host that keeps failing. How the limits
  fit together: [tuning notes](docs/tuning.md).
- **Conditional requests.** Unchanged Greenhouse and Ashby boards can answer `304 Not Modified`. That
  counts as a complete fetch with no changes, never as an empty board, and each board is still read
  in full once a day ([ADR 0010](docs/adr/0010-conditional-requests.md)).
- **Transactional outbox.** Posting changes and their outbox rows commit in one transaction, and
  rows are claimed with `FOR UPDATE SKIP LOCKED`, so nothing is lost and nothing is sent twice
  by two dispatchers ([ADR 0002](docs/adr/0002-transactional-outbox.md)).
- **No overlapping runs.** A session-level `pg_try_advisory_lock`; a second run exits cleanly.
  The lock disappears with the session if a process dies.
- **Start-up failures are recorded.** A process that dies before its run starts (invalid
  configuration, failed migration) writes a `FAILED` row to `run` with a short `error`: a category
  and exception type, never the raw message, which could contain hosts or user names. If the
  database itself is unreachable, only the exit code and the log show it.

### Testing approach

`./mvnw verify` runs everything and enforces formatting (Spotless, google-java-format) and a
JaCoCo gate of ≥85% line coverage on `domain` and `application` from unit tests alone.

| Kind | What it covers |
|---|---|
| Unit | Mappers driven by recorded fixtures and edge cases; change detection; table-driven criteria matching; backoff; run status; config and watchlist validation; digest rendering; use cases with in-memory ports. |
| Architecture | ArchUnit layering rules; no JPA. |
| Integration (Testcontainers Postgres) | Upsert + outbox commit together and roll back together; `SKIP LOCKED` claiming; advisory lock; retention; contract-shaped payload. |
| WireMock | Each source: 200, 429 with `Retry-After`, 500, timeout, 404, malformed JSON, empty board, Lever paging and EU host, Ashby unlisted jobs, circuit breaker opening. |
| GreenMail | One multipart digest per batch; SMTP failure leaves rows for retry. |
| End to end | Full Spring context, WireMock boards, Postgres, GreenMail: first run emails one digest, second run sends nothing, SMTP outage then recovery, failed board skips closure while others close and create. |

Fixtures are sanitized live responses; see [`fixtures/README.md`](src/test/resources/fixtures/README.md)
for when they were verified and what was observed.

### Deployment and IaC

An Azure Container Apps scheduled **job** (billed only while running, every 3 hours) in the
assistant's existing Container Apps environment, Postgres on Neon Free (direct endpoint — the
advisory lock needs a session), images on GHCR, Terraform in [`infra/azure/`](infra/azure/) with
HCP Terraform state. One-time setup and first-run steps:
[`infra/azure/README.md`](infra/azure/README.md). See
[ADR 0001](docs/adr/0001-scheduled-job.md) and [ADR 0004](docs/adr/0004-postgres-on-neon.md).

There is no log store in Azure (it would cost money). To see how the cloud runs are doing, query the
`run` table; to see traces and metrics, run it locally.

### Responsible use

- Only public JSON job-board APIs. No HTML scraping, no aggregators, no proxies, no CAPTCHA
  solving, no browser impersonation.
- Every request identifies the client: `User-Agent: job-posting-watcher/<version> (+<repo URL>)`.
- At most one request at a time per host, at least 1s apart by default; `Retry-After` is
  honoured; timeouts on every call; a circuit breaker backs off from failing hosts.
- A run every 3 hours fetches each board once (Lever: one request per 100 postings).
- Unlisted Ashby postings are ignored: the employer chose not to advertise them.

### Limitations

- Greenhouse has no workplace-type or pay fields; "remote" is inferred from location wording.
- Lever and Ashby do not return the company name; set `name:` per board in the watchlist.
- Only new postings are emailed in standalone mode; updates and closures are recorded (and sent
  to the assistant in integrated mode).
- Delivery is at-least-once: if the process dies after SMTP accepted a digest but before the rows
  were marked delivered, the next run sends that digest again.

### Decision records

| ADR | Decision |
|---|---|
| [0001](docs/adr/0001-scheduled-job.md) | Scheduled job, not an always-on service |
| [0002](docs/adr/0002-transactional-outbox.md) | Transactional outbox, not a message broker |
| [0003](docs/adr/0003-push-to-assistant-api.md) | Push to the assistant's API, not a shared database |
| [0004](docs/adr/0004-postgres-on-neon.md) | Postgres on Neon, not Cosmos DB |
| [0005](docs/adr/0005-jdbc-explicit-sql.md) | JDBC with explicit SQL, not JPA |
| [0006](docs/adr/0006-closure-detection-on-complete-fetches.md) | Closure detection only on complete fetches |
| [0007](docs/adr/0007-hmac-service-to-service-auth.md) | HMAC service-to-service auth to the assistant |
| [0008](docs/adr/0008-opentelemetry-tracing.md) | OpenTelemetry tracing: span events, links across the outbox |
| [0009](docs/adr/0009-opentelemetry-metrics-one-export-per-run.md) | OpenTelemetry metrics, exported once per run |
| [0010](docs/adr/0010-conditional-requests.md) | Conditional requests, with "not modified" as its own result |
