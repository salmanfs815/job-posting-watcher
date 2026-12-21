package ca.salmanfs.watcher.application.port;

import java.time.Instant;
import java.util.List;

/** The transactional outbox: events are written with the data change and delivered later. */
public interface OutboxRepository {

  /** Adds a pending event, due immediately. Must be called inside the posting's transaction. */
  void add(OutboxEvent event, String traceContext);

  /**
   * Locks and returns up to {@code limit} pending rows for the sink that are due at {@code now},
   * oldest first, skipping rows another dispatcher has locked. The lock lasts until the surrounding
   * transaction ends.
   */
  List<OutboxEntry> claimDue(String sink, Instant now, int limit);

  void markDelivered(long id, int attempts, Instant deliveredAt);

  void markForRetry(long id, int attempts, Instant nextAttemptAt, String error);

  void markFailed(long id, int attempts, String error);

  /** Ends a row as deliberately not delivered (digest cap), keeping the reason on the row. */
  void markSuppressed(long id, int attempts, Instant suppressedAt, String reason);

  /** Rows still waiting for delivery, across all sinks. */
  int countPending();

  /** Deletes rows delivered or suppressed before the cutoff; returns how many were removed. */
  int deleteDeliveredBefore(Instant cutoff);
}
