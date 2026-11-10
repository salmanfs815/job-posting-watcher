package ca.salmanfs.watcher.domain;

import static ca.salmanfs.watcher.domain.TestPostings.posting;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ChangeDetectorTest {

  private final Map<PostingKey, KnownPosting> known = new HashMap<>();

  private void know(Posting posting, boolean closed) {
    known.put(posting.key(), new KnownPosting(posting.key(), posting.contentHash(), closed));
  }

  @Test
  void newKeyIsCreated() {
    List<PostingChange> changes = ChangeDetector.detect(known, List.of(posting("1")), true);

    assertThat(changes).singleElement().isInstanceOf(PostingChange.Created.class);
    assertThat(changes.getFirst().type()).isEqualTo("posting.created");
  }

  @Test
  void unchangedPostingProducesNothing() {
    know(posting("1"), false);

    assertThat(ChangeDetector.detect(known, List.of(posting("1")), true)).isEmpty();
  }

  @Test
  void differentHashIsUpdated() {
    know(posting("1"), false);
    Posting edited = TestPostings.posting("1", "Principal Engineer").build();

    List<PostingChange> changes = ChangeDetector.detect(known, List.of(edited), true);

    assertThat(changes)
        .singleElement()
        .isEqualTo(new PostingChange.Updated(edited, false))
        .extracting(PostingChange::type)
        .isEqualTo("posting.updated");
  }

  @Test
  void missingFromCompleteFetchIsClosed() {
    know(posting("1"), false);
    know(posting("2"), false);

    List<PostingChange> changes = ChangeDetector.detect(known, List.of(posting("1")), true);

    assertThat(changes)
        .singleElement()
        .isEqualTo(new PostingChange.Closed(posting("2").key()))
        .extracting(PostingChange::type)
        .isEqualTo("posting.closed");
  }

  @Test
  void incompleteFetchNeverClosesAnything() {
    know(posting("1"), false);
    know(posting("2"), false);

    assertThat(ChangeDetector.detect(known, List.of(), false)).isEmpty();
  }

  @Test
  void alreadyClosedPostingIsNotClosedAgain() {
    know(posting("1"), true);

    assertThat(ChangeDetector.detect(known, List.of(), true)).isEmpty();
  }

  @Test
  void reappearingClosedPostingIsReopenedAsUpdate() {
    know(posting("1"), true);

    List<PostingChange> changes = ChangeDetector.detect(known, List.of(posting("1")), true);

    assertThat(changes).singleElement().isEqualTo(new PostingChange.Updated(posting("1"), true));
  }

  @Test
  void duplicateListingCountsOnce() {
    List<PostingChange> changes =
        ChangeDetector.detect(known, List.of(posting("1"), posting("1")), true);

    assertThat(changes).hasSize(1);
  }

  @Test
  void closuresAreReportedInKeyOrder() {
    know(posting("b"), false);
    know(posting("a"), false);

    assertThat(ChangeDetector.detect(known, List.of(), true))
        .extracting(change -> change.key().externalId())
        .containsExactly("a", "b");
  }
}
