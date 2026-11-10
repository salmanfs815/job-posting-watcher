package ca.salmanfs.watcher.application.port;

import ca.salmanfs.watcher.domain.CompanyBoard;
import java.util.List;

/** Where the list of boards to watch comes from: a YAML watchlist or the assistant's API. */
public interface WatchTargetSource {
  List<CompanyBoard> load();
}
