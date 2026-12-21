# Assistant stub (WireMock)

A local stand-in for the assistant's internal API, so integrated mode
(`WATCHER_TARGETS_SOURCE=assistant` + the assistant sink) can be run end to end without the
real assistant. Started by the `assistant-stub` Compose profile; see `docker-compose.yml`.

Mappings (shared contract: `contracts/watcher-assistant.openapi.yaml` in the assistant repo):

- `GET /internal/watch-targets` → one board: Greenhouse `gitlab` (a real, public board, same
  as `watchlist.example.yml`), so a run fetches real postings.
- `POST /internal/postings:batch` → echoes every submitted `eventId` back as
  `{"status": "applied", "error": null}` using WireMock response templating, so the watcher's
  outbox rows are marked delivered exactly as with the real assistant.

Deliberate simplifications — this is a stub, not a fake:

- **HMAC signatures are not verified.** Any `WATCHER_ASSISTANT_HMAC_SECRET` works locally.
  Never point this at anything real, and never expose the port beyond localhost (Compose binds
  it to `127.0.0.1:8089`).
- Nothing is stored: every batch is "applied", duplicates included, and there is no feed.
- Inspect what the watcher sent at <http://localhost:8089/__admin/requests> (WireMock's
  request journal), e.g. to check the signed headers and event payloads.
