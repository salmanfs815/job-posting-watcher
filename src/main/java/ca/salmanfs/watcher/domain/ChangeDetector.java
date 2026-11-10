package ca.salmanfs.watcher.domain;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Compares one board's freshly fetched postings with what is already known.
 *
 * <ul>
 *   <li>new key: {@code posting.created}
 *   <li>known key, different content hash: {@code posting.updated}
 *   <li>closed posting listed again: reopened, emitted as {@code posting.updated}
 *   <li>open posting missing from a <em>complete</em> fetch: {@code posting.closed}
 * </ul>
 *
 * Closures are never inferred from an incomplete fetch: absence only means "closed" when the whole
 * board was read successfully.
 */
public final class ChangeDetector {

  private ChangeDetector() {}

  public static List<PostingChange> detect(
      Map<PostingKey, KnownPosting> known, List<Posting> fetched, boolean fetchComplete) {
    List<PostingChange> changes = new ArrayList<>();
    Set<PostingKey> seen = new HashSet<>();

    for (Posting posting : fetched) {
      if (!seen.add(posting.key())) {
        continue; // a board listing the same posting twice counts once
      }
      KnownPosting previous = known.get(posting.key());
      if (previous == null) {
        changes.add(new PostingChange.Created(posting));
      } else if (previous.closed()) {
        changes.add(new PostingChange.Updated(posting, true));
      } else if (!previous.contentHash().equals(posting.contentHash())) {
        changes.add(new PostingChange.Updated(posting, false));
      }
    }

    if (fetchComplete) {
      known.values().stream()
          .filter(previous -> !previous.closed() && !seen.contains(previous.key()))
          .map(previous -> new PostingChange.Closed(previous.key()))
          .sorted((a, b) -> a.key().value().compareTo(b.key().value()))
          .forEach(changes::add);
    }
    return changes;
  }
}
