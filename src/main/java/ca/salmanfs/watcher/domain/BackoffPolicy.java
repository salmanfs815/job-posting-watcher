package ca.salmanfs.watcher.domain;

import java.time.Duration;
import java.util.Objects;

/**
 * Retry schedule for outbox deliveries: {@code min(base × 2^attempts, cap)} plus proportional
 * jitter, giving up after {@code maxAttempts}.
 *
 * @param jitterFactor upper bound of the random extra delay as a fraction of the computed delay
 *     (0.2 adds between 0% and 20%)
 */
public record BackoffPolicy(Duration base, Duration cap, int maxAttempts, double jitterFactor) {

  public BackoffPolicy {
    Objects.requireNonNull(base, "base");
    Objects.requireNonNull(cap, "cap");
    if (base.isZero() || base.isNegative()) {
      throw new IllegalArgumentException("Backoff base must be positive");
    }
    if (cap.compareTo(base) < 0) {
      throw new IllegalArgumentException("Backoff cap must not be smaller than the base");
    }
    if (maxAttempts < 1) {
      throw new IllegalArgumentException("maxAttempts must be at least 1");
    }
    if (jitterFactor < 0 || jitterFactor > 1) {
      throw new IllegalArgumentException("jitterFactor must be between 0 and 1");
    }
  }

  /**
   * Delay before the next attempt.
   *
   * @param previousAttempts attempts made before the one that just failed (0 for the first failure)
   * @param random a value in [0, 1) supplied by the caller so the calculation stays deterministic
   */
  public Duration delayAfter(int previousAttempts, double random) {
    if (previousAttempts < 0) {
      throw new IllegalArgumentException("previousAttempts must not be negative");
    }
    long capMillis = cap.toMillis();
    long baseMillis = base.toMillis();
    // 2^attempts overflows quickly; once the shift would exceed the cap, the cap wins anyway.
    long exponential =
        previousAttempts >= 31 || baseMillis > (capMillis >> previousAttempts)
            ? capMillis
            : baseMillis << previousAttempts;
    long delay = Math.min(exponential, capMillis);
    long jitter = (long) (delay * jitterFactor * Math.clamp(random, 0.0, 1.0));
    return Duration.ofMillis(delay + jitter);
  }

  /** True when {@code attemptsMade} has used up the budget and the delivery should be failed. */
  public boolean exhausted(int attemptsMade) {
    return attemptsMade >= maxAttempts;
  }
}
