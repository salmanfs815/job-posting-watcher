package ca.salmanfs.watcher.application;

import ca.salmanfs.watcher.domain.CompanyBoard;

/**
 * What ingesting one board produced.
 *
 * @param closureChecked false when the fetch was incomplete and closure detection was skipped
 * @param error the failure reason, or {@code null} on success
 */
public record TargetResult(
    CompanyBoard board,
    boolean success,
    int fetched,
    int created,
    int updated,
    int closed,
    boolean closureChecked,
    String error) {

  static TargetResult failed(CompanyBoard board, String error) {
    return new TargetResult(board, false, 0, 0, 0, 0, false, error);
  }
}
