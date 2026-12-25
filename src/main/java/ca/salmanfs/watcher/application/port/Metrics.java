package ca.salmanfs.watcher.application.port;

import java.time.Duration;

/**
 * Metrics port (ADR 0009). The application layer says what happened; the OpenTelemetry adapter
 * decides how it is recorded and exported. Implementations must never throw: a telemetry problem is
 * not a reason to fail a run.
 */
public interface Metrics {

  /** A board was ingested; zero counts are recorded too, so "nothing new" is visible. */
  void targetSucceeded(String source, int created, int updated, int closed);

  /** A board failed for this run. */
  void targetFailed(String source);

  /**
   * One board fetch, including its retries and rate-limit waits.
   *
   * @param outcome {@code success}, {@code not_modified} or {@code failure}
   */
  void fetched(String source, String outcome, Duration duration);

  /** Outcomes of one dispatch pass over a sink. */
  void dispatched(String sink, int delivered, int failed, int retrying, int suppressed);

  /** The run is over: records its duration and exports everything recorded since the last run. */
  void runFinished(String status, Duration duration);

  /** Records nothing, for tests and for running with telemetry off. */
  Metrics NOOP =
      new Metrics() {
        @Override
        public void targetSucceeded(String source, int created, int updated, int closed) {}

        @Override
        public void targetFailed(String source) {}

        @Override
        public void fetched(String source, String outcome, Duration duration) {}

        @Override
        public void dispatched(
            String sink, int delivered, int failed, int retrying, int suppressed) {}

        @Override
        public void runFinished(String status, Duration duration) {}
      };
}
