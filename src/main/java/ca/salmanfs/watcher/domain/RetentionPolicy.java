package ca.salmanfs.watcher.domain;

import java.time.Duration;
import java.util.Objects;

/** How long finished data is kept before pruning; keeps the free-tier database small. */
public record RetentionPolicy(Duration closedPostings, Duration deliveredOutbox, Duration runs) {

  public RetentionPolicy {
    requirePositive(closedPostings, "closedPostings");
    requirePositive(deliveredOutbox, "deliveredOutbox");
    requirePositive(runs, "runs");
  }

  public static RetentionPolicy defaults() {
    return new RetentionPolicy(Duration.ofDays(90), Duration.ofDays(14), Duration.ofDays(90));
  }

  private static void requirePositive(Duration value, String name) {
    Objects.requireNonNull(value, name);
    if (value.isZero() || value.isNegative()) {
      throw new IllegalArgumentException("Retention '" + name + "' must be positive");
    }
  }
}
