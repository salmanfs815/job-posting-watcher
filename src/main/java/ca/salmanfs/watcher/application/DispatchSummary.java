package ca.salmanfs.watcher.application;

/**
 * Totals of one dispatch pass.
 *
 * @param delivered rows a sink accepted
 * @param failed rows permanently failed (rejected, or out of attempts)
 * @param retrying rows that hit a transient failure and stay pending for a later attempt
 * @param suppressed rows deliberately not delivered (digest cap), reason recorded on the row
 */
public record DispatchSummary(int delivered, int failed, int retrying, int suppressed) {

  static final DispatchSummary NONE = new DispatchSummary(0, 0, 0, 0);

  DispatchSummary(int delivered, int failed, int retrying) {
    this(delivered, failed, retrying, 0);
  }

  DispatchSummary plus(DispatchSummary other) {
    return new DispatchSummary(
        delivered + other.delivered,
        failed + other.failed,
        retrying + other.retrying,
        suppressed + other.suppressed);
  }
}
