-- Last known state of every posting the watcher has seen.
CREATE TABLE posting (
    key                   text PRIMARY KEY,              -- platform:token:externalId
    target_key            text        NOT NULL,          -- platform:token
    platform              text        NOT NULL,
    external_id           text        NOT NULL,
    company               text        NOT NULL,
    title                 text        NOT NULL,
    locations             jsonb       NOT NULL DEFAULT '[]'::jsonb,
    remote                text        NOT NULL,
    department            text,
    employment_type       text,
    compensation_min      numeric,
    compensation_max      numeric,
    compensation_currency text,
    compensation_interval text,
    url                   text,
    apply_url             text,
    description_text      text        NOT NULL DEFAULT '',
    published_at          timestamptz,
    updated_at            timestamptz,
    content_hash          text        NOT NULL,
    first_seen_at         timestamptz NOT NULL,
    last_seen_at          timestamptz NOT NULL,
    closed_at             timestamptz
);

CREATE INDEX posting_target_key_idx ON posting (target_key);
CREATE INDEX posting_closed_at_idx ON posting (closed_at) WHERE closed_at IS NOT NULL;

-- Health of each watched board across runs.
CREATE TABLE watch_target_state (
    target_key           text PRIMARY KEY,
    last_success_at      timestamptz,
    last_failure_at      timestamptz,
    last_error           text,
    consecutive_failures integer NOT NULL DEFAULT 0,
    last_etag            text,
    last_modified        text
);

-- Transactional outbox: one row per change per sink, written with the posting change.
CREATE TABLE outbox (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id        uuid        NOT NULL UNIQUE,
    sink            text        NOT NULL,
    event_type      text        NOT NULL,
    payload         jsonb       NOT NULL,
    status          text        NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'DELIVERED', 'FAILED')),
    attempts        integer     NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL,
    last_error      text,
    trace_context   text,                                -- W3C traceparent of the creating run
    created_at      timestamptz NOT NULL,
    delivered_at    timestamptz
);

CREATE INDEX outbox_dispatch_idx ON outbox (sink, status, next_attempt_at);

-- One row per run: the source of truth for what happened.
CREATE TABLE run (
    id                uuid PRIMARY KEY,
    started_at        timestamptz NOT NULL,
    finished_at       timestamptz,
    mode              text        NOT NULL,
    targets_attempted integer     NOT NULL DEFAULT 0,
    targets_succeeded integer     NOT NULL DEFAULT 0,
    targets_failed    integer     NOT NULL DEFAULT 0,
    postings_created  integer     NOT NULL DEFAULT 0,
    postings_updated  integer     NOT NULL DEFAULT 0,
    postings_closed   integer     NOT NULL DEFAULT 0,
    outbox_delivered  integer     NOT NULL DEFAULT 0,
    outbox_failed     integer     NOT NULL DEFAULT 0,
    exit_status       text        NOT NULL
);

CREATE INDEX run_started_at_idx ON run (started_at);
