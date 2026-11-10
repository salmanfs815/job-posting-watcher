package ca.salmanfs.watcher.adapters.targets.yaml;

import ca.salmanfs.watcher.application.port.WatchTargetSource;
import ca.salmanfs.watcher.domain.CompanyBoard;
import java.util.List;

/** Standalone mode: the boards to watch come from the validated watchlist file. */
public final class YamlWatchTargetSource implements WatchTargetSource {

  private final Watchlist watchlist;

  public YamlWatchTargetSource(Watchlist watchlist) {
    this.watchlist = watchlist;
  }

  @Override
  public List<CompanyBoard> load() {
    return watchlist.boards();
  }
}
