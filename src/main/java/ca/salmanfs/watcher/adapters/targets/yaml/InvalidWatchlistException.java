package ca.salmanfs.watcher.adapters.targets.yaml;

/** The watchlist file is missing, unreadable or invalid. The message says what to fix. */
public class InvalidWatchlistException extends RuntimeException {

  public InvalidWatchlistException(String message) {
    super(message);
  }

  public InvalidWatchlistException(String message, Throwable cause) {
    super(message, cause);
  }
}
