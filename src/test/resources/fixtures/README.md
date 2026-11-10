# Source fixtures

Responses from the public job-board APIs, used by the mapper unit tests and the WireMock
integration tests.

| File | Origin | Verified |
|------|--------|----------|
| `greenhouse/board.json` | Live `GET https://boards-api.greenhouse.io/v1/boards/{token}/jobs?content=true` | 2026-11-09 |
| `lever/postings.json` | Live `GET https://api.lever.co/v0/postings/{company}?mode=json` | 2026-11-09 |
| `ashby/board.json` | Live `GET https://api.ashbyhq.com/posting-api/job-board/{name}?includeCompensation=true` | 2026-11-09 |
| `*/edge-cases.json` | Hand-written in the live shape, for cases the sampled boards did not contain | 2026-11-09 |

## How the live fixtures were sanitized

- Four representative postings were kept per source (multiple locations, no offices, hourly pay,
  missing commitment, several compensation components, and so on).
- Company names, board tokens and URLs were replaced with `examplecorp`, `examplelabs` and
  `examplestartup`; posting and component ids were replaced with synthetic ones.
- Long descriptions were cut after the first block element past ~450 characters. Greenhouse
  `content` stays HTML-escaped exactly as the API returns it.
- Field names, nesting, types and value formats are unchanged.

## Observations recorded while verifying (2026-11-09)

- **Greenhouse:** `location.name` can hold several locations separated by `;`. There is no
  workplace-type, employment-type or pay field. `meta.total` equals the number of jobs returned.
  Unknown board: `404 {"status":404,"error":"Job not found"}`. Sends a weak `ETag`.
- **Lever:** `skip`/`limit` paging works; a page past the end returns `[]`. `workplaceType` is
  `onsite|hybrid|remote`. `salaryRange` (`min`, `max`, `currency`, `interval` such as
  `per-year-salary` or `per-hour-wage`) appears only on some boards. No company name in the
  response. Unknown board: `404 {"ok":false,"error":"Document not found"}`, same on
  `api.eu.lever.co`.
- **Ashby:** one response holds the whole board. `isListed`, `workplaceType` (`Remote`, `Hybrid`,
  `OnSite`), `employmentType` (e.g. `FullTime`), `compensation.summaryComponents[]` with
  `compensationType` `Salary`, `EquityPercentage`, `Bonus`, `Commission` and intervals like
  `1 YEAR`. No company name in the response. Unknown board: `404` with a plain-text body.
  Sends a weak `ETag` and `cache-control: max-age=60`.
