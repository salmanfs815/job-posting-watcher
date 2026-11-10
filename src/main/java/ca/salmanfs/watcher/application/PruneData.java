package ca.salmanfs.watcher.application;

import ca.salmanfs.watcher.application.port.Clock;
import ca.salmanfs.watcher.application.port.OutboxRepository;
import ca.salmanfs.watcher.application.port.PostingRepository;
import ca.salmanfs.watcher.application.port.RunRepository;
import ca.salmanfs.watcher.domain.RetentionPolicy;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Applies the retention policy so the database stays well inside the free tier. */
public final class PruneData {

  private static final Logger log = LoggerFactory.getLogger(PruneData.class);

  private final PostingRepository postings;
  private final OutboxRepository outbox;
  private final RunRepository runs;
  private final RetentionPolicy retention;
  private final Clock clock;

  public PruneData(
      PostingRepository postings,
      OutboxRepository outbox,
      RunRepository runs,
      RetentionPolicy retention,
      Clock clock) {
    this.postings = postings;
    this.outbox = outbox;
    this.runs = runs;
    this.retention = retention;
    this.clock = clock;
  }

  /** Counts of rows removed by one pruning pass. */
  public record Pruned(int postings, int outboxRows, int runs) {}

  public Pruned prune() {
    Instant now = clock.now();
    Pruned pruned =
        new Pruned(
            postings.deleteClosedBefore(now.minus(retention.closedPostings())),
            outbox.deleteDeliveredBefore(now.minus(retention.deliveredOutbox())),
            runs.deleteStartedBefore(now.minus(retention.runs())));
    if (pruned.postings() + pruned.outboxRows() + pruned.runs() > 0) {
      log.info(
          "Pruned {} closed postings, {} delivered outbox rows, {} old runs",
          pruned.postings(),
          pruned.outboxRows(),
          pruned.runs());
    }
    return pruned;
  }
}
