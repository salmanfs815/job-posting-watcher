package ca.salmanfs.watcher.application.port;

import ca.salmanfs.watcher.domain.KnownPosting;
import ca.salmanfs.watcher.domain.Posting;
import ca.salmanfs.watcher.domain.PostingKey;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;

/** Stores the last known state of every posting. */
public interface PostingRepository {

  /** Every posting ever seen for the board, open or closed, keyed for change detection. */
  Map<PostingKey, KnownPosting> findKnownByTarget(String targetKey);

  /** Inserts or replaces the posting and marks it open (a closed posting is reopened). */
  void upsert(Posting posting, Instant seenAt);

  void markClosed(PostingKey key, Instant closedAt);

  /** Records that the given postings were present in a fetch at {@code seenAt}. */
  void markSeen(String targetKey, Collection<PostingKey> keys, Instant seenAt);

  /**
   * Records that every open posting of the board was still listed, unchanged, at {@code seenAt}.
   */
  void markOpenSeen(String targetKey, Instant seenAt);

  /** Deletes postings closed before the cutoff; returns how many were removed. */
  int deleteClosedBefore(Instant cutoff);
}
