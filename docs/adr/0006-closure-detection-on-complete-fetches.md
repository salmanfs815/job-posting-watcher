# 6. Closure detection only on complete company-board fetches

- Status: accepted
- Date: 2026-11-09

## Context

None of the three APIs reports that a posting was closed; a closed posting simply stops being
listed. All three return a company's complete listing (Lever across pages), so absence can be
inferred, but only if the listing really was complete. A timeout, a 5xx, a page that failed, a
posting that could not be mapped, or a board API that changed shape would otherwise make every
posting look closed and flood the assistant with false `posting.closed` events.

## Decision

A posting is closed only when it is missing from a **successful and complete** fetch of its
board. A fetch is incomplete when:

- the request failed after retries (the target fails for this run);
- any posting in the response could not be mapped;
- Greenhouse's `meta.total` disagrees with the number of jobs returned;
- a Lever board has more pages than the configured page budget.

In those cases creations and updates are still applied for the postings that were read, but
closure detection is skipped for that board in that run. A closed posting that reappears is
reopened and emitted as `posting.updated`.

An empty, successful response is treated as complete: a company that removes all its postings
legitimately closes them.

## Consequences

- No false closures from transient errors or partial data; at worst a closure is reported one
  run late.
- An incomplete board is visible in the logs and in `watch_target_state`.
- Unlisted Ashby jobs are filtered out before detection, so a job that becomes unlisted is
  reported as closed, which matches what a job seeker can see.
