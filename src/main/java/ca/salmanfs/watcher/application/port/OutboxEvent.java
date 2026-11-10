package ca.salmanfs.watcher.application.port;

import ca.salmanfs.watcher.domain.Posting;
import ca.salmanfs.watcher.domain.PostingChange;
import ca.salmanfs.watcher.domain.PostingKey;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One change addressed to one sink. Mirrors an event of the shared watcher/assistant contract.
 *
 * @param eventId idempotency key; unique per row, so the same change sent to two sinks has two ids
 * @param posting the full posting, or {@code null} for {@code posting.closed}
 */
public record OutboxEvent(
    UUID eventId, String sink, String type, Instant occurredAt, PostingKey key, Posting posting) {

  public OutboxEvent {
    Objects.requireNonNull(eventId, "eventId");
    Objects.requireNonNull(sink, "sink");
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(occurredAt, "occurredAt");
    Objects.requireNonNull(key, "key");
  }

  public static OutboxEvent of(UUID eventId, String sink, PostingChange change, Instant at) {
    Posting posting =
        switch (change) {
          case PostingChange.Created created -> created.posting();
          case PostingChange.Updated updated -> updated.posting();
          case PostingChange.Closed closed -> null;
        };
    return new OutboxEvent(eventId, sink, change.type(), at, change.key(), posting);
  }
}
