# Tuning the job-board HTTP client

Every setting is under `watcher.http` in [`application.yml`](../src/main/resources/application.yml)
and can be set by environment variable ([`.env.example`](../.env.example)). The defaults suit a few
dozen boards every 3 hours. Watch "Board failures" and "Mean fetch time" on the local dashboard
before changing them.

## Rate limit

`min-request-interval` (1s) is the spacing between requests **per host**, and retries count too. All
Greenhouse boards share one host, so 40 of them take at least 40 seconds.

- Raise it if a source answers `429`. There is little reason to lower it: runs are hours apart.
- The Azure job is stopped after 30 minutes, so allow for boards × interval, plus one request per 100
  postings for Lever.

## Retries

`max-attempts` (4) covers timeouts, connection errors, 5xx and 429, with waits of about 1, 2 and 4
seconds plus or minus jitter, or as long as `Retry-After` asks. A `Retry-After` above
`max-retry-after` (60s) fails the board for this run; the next run tries again.

## Circuit breaker

One breaker per host, over the last `window-size` (10) requests. It opens when at least
`minimum-calls` (10) were made and `failure-rate-percent` (50) of them failed, and then blocks the
host for `open-duration` (60s). A 404 does not count, because it says nothing about the host.

Each retry is a request to the breaker, so **one dead board makes `max-attempts` failed calls**. Keep

    max-attempts / minimum-calls < failure-rate-percent

or a single dead board blocks every other board on its host. With the defaults that is 4 / 10 = 40%.
(`minimum-calls` was 6 until December 2026, where one dead board after a few good ones was enough.)
Two dead boards in a row do open it, which is intended: that looks like a host problem.

Boards skipped while the breaker is open fail for this run only, and nothing is closed.

## Conditional requests

`full-fetch-interval` (24h) is how long "not modified" answers are trusted before a board is read in
full again ([ADR 0010](adr/0010-conditional-requests.md)). Set it to `0` to rule them out while
investigating a missing or stale posting.
