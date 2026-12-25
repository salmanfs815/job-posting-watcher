# 10. Conditional requests, with "not modified" as its own result

- Status: accepted
- Date: 2026-12-25

## Context

Most boards do not change between two runs, yet every run downloads and compares all of them. HTTP
has an answer: send back the `ETag` or `Last-Modified` of the last response, and the API can reply
`304 Not Modified` with no body.

The danger is closure detection (ADR 0006). A `304` has no postings in it. Read as an empty
listing, it would close every posting of the board.

| API | Sends (live check 2026-11-09) | Conditional requests |
|---|---|---|
| Greenhouse | weak `ETag` | yes |
| Ashby | weak `ETag` | yes |
| Lever | nothing recorded; the listing is paged | no: a validator would cover one page, not the board |

## Decision

- **"Not modified" is a separate result, not an empty listing.** `FetchResult.postings()` throws for
  it, so a mistake fails one board for one run instead of closing its postings. It counts as a
  complete fetch with no changes.
- **Validators are kept only from complete listings.** After an incomplete one, a `304` would mean
  "same as the listing whose closures were never checked", and closures could be missed for as long
  as the board stays the same.
- **Each board is still read in full at least every 24 hours** (`watcher.http.full-fetch-interval`).
  A `304` does not extend that. It limits the damage of a wrong `304`, and lets a new release or an
  edited company name in the watchlist reach unchanged boards within a day. `0` turns conditional
  requests off.
- **A `304` to an unconditional request is a failure**, like any other unexpected status.
- Validators saved before this change are not trusted: `last_full_fetch_at` starts out null, so each
  board is read in full once.

## Consequences

- Unchanged Greenhouse and Ashby boards cost one small request in most runs.
- If an API sends validators but never answers `304`, nothing breaks; the board is read in full.
- A change that alters how postings are mapped takes up to a day to reach every board.
