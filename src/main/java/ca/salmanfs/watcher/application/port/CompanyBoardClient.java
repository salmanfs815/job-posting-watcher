package ca.salmanfs.watcher.application.port;

import ca.salmanfs.watcher.domain.CompanyBoard;
import ca.salmanfs.watcher.domain.Platform;

/**
 * Reads one company's complete listing from one platform. Supporting another applicant tracking
 * system means adding one implementation of this interface.
 */
public interface CompanyBoardClient {

  Platform platform();

  /**
   * Fetches the whole board, or learns that it has not changed since {@code previous}. Sources that
   * cannot tell simply ignore {@code previous} and return the listing.
   *
   * @throws BoardFetchException when the board could not be read after retries
   */
  FetchResult fetch(CompanyBoard board, Validators previous);

  /** Fetches the whole board unconditionally. */
  default FetchResult fetch(CompanyBoard board) {
    return fetch(board, Validators.NONE);
  }
}
