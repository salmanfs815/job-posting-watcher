package ca.salmanfs.watcher.application.port;

/**
 * HTTP cache validators of a board's last complete listing, exactly as the API sent them. Sending
 * them back lets the API answer "not modified" instead of the whole board.
 */
public record Validators(String etag, String lastModified) {

  /** Nothing to compare with: the board is read in full. */
  public static final Validators NONE = new Validators(null, null);
}
