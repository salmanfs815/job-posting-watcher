package ca.salmanfs.watcher.application.port;

import java.time.Duration;

/** What happened to one outbox entry when a sink tried to deliver it. */
public sealed interface DeliveryResult {

  /** The sink accepted the event (or reported it as an already-applied duplicate). */
  record Delivered() implements DeliveryResult {}

  /**
   * A transient failure: timeouts, connection errors, 5xx, 429.
   *
   * @param retryAfter the minimum wait the receiver asked for, or {@code null}
   */
  record Retry(String error, Duration retryAfter) implements DeliveryResult {}

  /** A permanent failure that retrying cannot fix, such as a validation error. */
  record Rejected(String error) implements DeliveryResult {}

  static DeliveryResult delivered() {
    return new Delivered();
  }

  static DeliveryResult retry(String error) {
    return new Retry(error, null);
  }

  static DeliveryResult rejected(String error) {
    return new Rejected(error);
  }
}
