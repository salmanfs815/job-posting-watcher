package ca.salmanfs.watcher.domain;

import java.util.Objects;

/** What the watcher remembers about a posting between runs, as far as change detection cares. */
public record KnownPosting(PostingKey key, ContentHash contentHash, boolean closed) {

  public KnownPosting {
    Objects.requireNonNull(key, "key");
    Objects.requireNonNull(contentHash, "contentHash");
  }
}
