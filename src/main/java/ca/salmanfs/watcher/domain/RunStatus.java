package ca.salmanfs.watcher.domain;

/** Outcome of one watcher run. */
public enum RunStatus {
  /** The run is in progress (or the process died before it could record an outcome). */
  RUNNING,
  /** Every target was ingested and nothing was permanently failed in dispatch. */
  SUCCEEDED,
  /** The run completed, but some targets failed or some deliveries were permanently failed. */
  PARTIAL,
  /**
   * Nothing useful happened: targets could not be loaded, every target failed, or dispatch broke.
   */
  FAILED,
  /** Another run held the lock, so this one did nothing. Never persisted. */
  SKIPPED;

  /** Process exit code for {@code once} mode: only a failed run is an error for the scheduler. */
  public int exitCode() {
    return this == FAILED ? 1 : 0;
  }
}
