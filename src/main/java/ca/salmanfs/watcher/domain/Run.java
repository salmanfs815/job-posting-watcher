package ca.salmanfs.watcher.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** The record of one watcher run; the source of truth for "what happened last time". */
public record Run(
    UUID id,
    Instant startedAt,
    Instant finishedAt,
    String mode,
    int targetsAttempted,
    int targetsSucceeded,
    int targetsFailed,
    int postingsCreated,
    int postingsUpdated,
    int postingsClosed,
    int outboxDelivered,
    int outboxFailed,
    RunStatus status) {

  public Run {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(startedAt, "startedAt");
    Objects.requireNonNull(mode, "mode");
    Objects.requireNonNull(status, "status");
  }

  public static Run started(UUID id, Instant startedAt, String mode) {
    return new Run(id, startedAt, null, mode, 0, 0, 0, 0, 0, 0, 0, 0, RunStatus.RUNNING);
  }

  /** A run that did nothing because another run held the lock. */
  public static Run skipped(UUID id, Instant at, String mode) {
    return new Run(id, at, at, mode, 0, 0, 0, 0, 0, 0, 0, 0, RunStatus.SKIPPED);
  }

  public Run withTargetSucceeded(int created, int updated, int closed) {
    return new Run(
        id,
        startedAt,
        finishedAt,
        mode,
        targetsAttempted + 1,
        targetsSucceeded + 1,
        targetsFailed,
        postingsCreated + created,
        postingsUpdated + updated,
        postingsClosed + closed,
        outboxDelivered,
        outboxFailed,
        status);
  }

  public Run withTargetFailed() {
    return new Run(
        id,
        startedAt,
        finishedAt,
        mode,
        targetsAttempted + 1,
        targetsSucceeded,
        targetsFailed + 1,
        postingsCreated,
        postingsUpdated,
        postingsClosed,
        outboxDelivered,
        outboxFailed,
        status);
  }

  public Run withDispatch(int delivered, int failed) {
    return new Run(
        id,
        startedAt,
        finishedAt,
        mode,
        targetsAttempted,
        targetsSucceeded,
        targetsFailed,
        postingsCreated,
        postingsUpdated,
        postingsClosed,
        outboxDelivered + delivered,
        outboxFailed + failed,
        status);
  }

  /**
   * Closes the run and derives its status.
   *
   * @param fatal true when something outside per-target isolation broke (targets could not be
   *     loaded, dispatch threw)
   */
  public Run finished(Instant at, boolean fatal) {
    RunStatus outcome;
    if (fatal || (targetsAttempted > 0 && targetsSucceeded == 0)) {
      outcome = RunStatus.FAILED;
    } else if (targetsFailed > 0 || outboxFailed > 0) {
      outcome = RunStatus.PARTIAL;
    } else {
      outcome = RunStatus.SUCCEEDED;
    }
    return new Run(
        id,
        startedAt,
        at,
        mode,
        targetsAttempted,
        targetsSucceeded,
        targetsFailed,
        postingsCreated,
        postingsUpdated,
        postingsClosed,
        outboxDelivered,
        outboxFailed,
        outcome);
  }
}
