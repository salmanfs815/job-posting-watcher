# 7. HMAC service-to-service auth to the assistant

- Status: accepted
- Date: 2026-12-21

## Context

Integrated mode calls the assistant's internal API (`GET /internal/watch-targets`, `POST
/internal/postings:batch`). The brief preferred OAuth 2.0 client credentials with an Entra
External ID application role, with HMAC-SHA256 request signing as the fallback. External ID
machine-to-machine authentication is a premium add-on billed per transaction, which breaks the $0
hosting constraint; the assistant side settled this in its ADR 0006.

## Decision

Sign every request with HMAC-SHA256 over `timestamp + "\n" + method + "\n" + path + "\n" +
sha256_hex(body)`, sent as `X-Watcher-Timestamp` (Unix seconds) and `X-Watcher-Signature` (hex).
The assistant rejects requests older than five minutes and compares in constant time; it accepts
a current and a previous secret so rotation does not drop events.

The shared secret is configuration only (`WATCHER_ASSISTANT_HMAC_SECRET`), never committed. A 401
from the assistant is treated as retryable, not permanent: it means the secret is wrong or clocks
are skewed, both operator-fixable, and queued events should deliver once fixed (the outbox
attempt cap still bounds this).

## Consequences

- No token cache or refresh logic; each request is self-contained.
- Clock skew beyond five minutes breaks delivery until fixed; both sides run on NTP-synced cloud
  hosts, and the failure is loud in logs.
- The secret is a single shared credential: anyone holding it can impersonate the watcher, so it
  lives only in platform secret stores (Container Apps secrets / GitHub Actions secrets).
