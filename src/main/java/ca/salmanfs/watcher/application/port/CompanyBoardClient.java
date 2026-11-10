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
   * Fetches the whole board.
   *
   * @throws BoardFetchException when the board could not be read after retries
   */
  FetchResult fetch(CompanyBoard board);
}
