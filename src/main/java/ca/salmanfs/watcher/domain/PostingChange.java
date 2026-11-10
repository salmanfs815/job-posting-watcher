package ca.salmanfs.watcher.domain;

import java.util.Objects;

/** A change the watcher detected for one posting during one run. */
public sealed interface PostingChange {

  String CREATED = "posting.created";
  String UPDATED = "posting.updated";
  String CLOSED = "posting.closed";

  PostingKey key();

  /** Event type as named in the shared contract. */
  String type();

  /** A posting whose key has never been seen before. */
  record Created(Posting posting) implements PostingChange {
    public Created {
      Objects.requireNonNull(posting, "posting");
    }

    @Override
    public PostingKey key() {
      return posting.key();
    }

    @Override
    public String type() {
      return CREATED;
    }
  }

  /**
   * A known posting whose material content changed, or a closed posting that reappeared.
   *
   * @param reopened true when the posting had been closed and is listed again
   */
  record Updated(Posting posting, boolean reopened) implements PostingChange {
    public Updated {
      Objects.requireNonNull(posting, "posting");
    }

    @Override
    public PostingKey key() {
      return posting.key();
    }

    @Override
    public String type() {
      return UPDATED;
    }
  }

  /** An open posting that is missing from a successful, complete fetch of its board. */
  record Closed(PostingKey key) implements PostingChange {
    public Closed {
      Objects.requireNonNull(key, "key");
    }

    @Override
    public String type() {
      return CLOSED;
    }
  }
}
