package ca.salmanfs.watcher.adapters.targets.yaml;

import ca.salmanfs.watcher.domain.CompanyBoard;
import ca.salmanfs.watcher.domain.MatchCriteria;
import java.util.List;

/**
 * A validated standalone watchlist: which boards to watch, which new postings are worth an email,
 * and which sinks the file switches on.
 *
 * @param emailEnabled null when the file does not say
 * @param emailTo digest recipient from the file, or null
 * @param assistantEnabled null when the file does not say
 */
public record Watchlist(
    List<CompanyBoard> boards,
    MatchCriteria criteria,
    Boolean emailEnabled,
    String emailTo,
    Boolean assistantEnabled) {

  public Watchlist {
    boards = List.copyOf(boards);
  }

  /** The watchlist used when targets come from somewhere else: no boards, match everything. */
  public static Watchlist empty() {
    return new Watchlist(List.of(), MatchCriteria.matchAll(), null, null, null);
  }
}
