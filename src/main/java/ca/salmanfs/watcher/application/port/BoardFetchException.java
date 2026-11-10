package ca.salmanfs.watcher.application.port;

/** A board could not be fetched or understood; the target fails for this run only. */
public class BoardFetchException extends RuntimeException {

  public BoardFetchException(String message) {
    super(message);
  }

  public BoardFetchException(String message, Throwable cause) {
    super(message, cause);
  }
}
