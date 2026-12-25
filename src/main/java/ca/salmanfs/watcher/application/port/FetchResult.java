package ca.salmanfs.watcher.application.port;

import ca.salmanfs.watcher.domain.Posting;
import java.util.List;

/**
 * The outcome of a successful board fetch: a listing, or "not modified since the last complete
 * one".
 *
 * <p>"Not modified" is not an empty listing. Treating it as one would close every posting of the
 * board, so {@link #postings()} throws instead of returning an empty list.
 *
 * @param complete false when some postings could not be read or mapped; closure detection is
 *     skipped for the board in that case
 * @param validators the caching headers the API sent with this listing, if any
 */
public record FetchResult(
    List<Posting> postings, boolean complete, Validators validators, boolean notModified) {

  public FetchResult {
    postings = List.copyOf(postings);
  }

  public FetchResult(List<Posting> postings, boolean complete, Validators validators) {
    this(postings, complete, validators, false);
  }

  public static FetchResult complete(List<Posting> postings) {
    return new FetchResult(postings, true, Validators.NONE);
  }

  /** The API confirmed that nothing changed since the listing the sent validators belong to. */
  public static FetchResult unchanged() {
    return new FetchResult(List.of(), true, Validators.NONE, true);
  }

  @Override
  public List<Posting> postings() {
    if (notModified) {
      throw new IllegalStateException("A 'not modified' result has no listing to read");
    }
    return postings;
  }
}
