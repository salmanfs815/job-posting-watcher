package ca.salmanfs.watcher.application.port;

import ca.salmanfs.watcher.domain.PostingChange;
import java.util.List;
import java.util.Map;

/**
 * A destination for posting changes. Adding a message broker later means adding one implementation
 * of this interface.
 */
public interface Sink {

  /** Stable name stored on outbox rows, e.g. {@code email}. */
  String name();

  /** Whether this sink wants an outbox row for the change. */
  boolean accepts(PostingChange change);

  /** The most entries {@link #deliver} takes at once. */
  int maxBatchSize();

  /**
   * Attempts delivery and reports a result per entry id. An entry missing from the result is
   * treated as a transient failure. Implementations report failures through results; an exception
   * is treated as a transient failure of the whole batch.
   */
  Map<Long, DeliveryResult> deliver(List<OutboxEntry> entries);
}
