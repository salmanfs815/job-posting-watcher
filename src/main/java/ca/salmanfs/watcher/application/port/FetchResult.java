package ca.salmanfs.watcher.application.port;

import ca.salmanfs.watcher.domain.Posting;
import java.util.List;

/**
 * The outcome of a successful board fetch.
 *
 * @param complete false when some postings could not be read or mapped; closure detection is
 *     skipped for the board in that case
 * @param etag the response's {@code ETag}, if the API sent one
 * @param lastModified the response's {@code Last-Modified}, if the API sent one
 */
public record FetchResult(
    List<Posting> postings, boolean complete, String etag, String lastModified) {

  public FetchResult {
    postings = List.copyOf(postings);
  }

  public static FetchResult complete(List<Posting> postings) {
    return new FetchResult(postings, true, null, null);
  }
}
