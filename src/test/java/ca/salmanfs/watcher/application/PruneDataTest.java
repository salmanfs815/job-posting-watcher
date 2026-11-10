package ca.salmanfs.watcher.application;

import static ca.salmanfs.watcher.domain.TestPostings.posting;
import static org.assertj.core.api.Assertions.assertThat;

import ca.salmanfs.watcher.application.port.OutboxEvent;
import ca.salmanfs.watcher.domain.PostingChange;
import ca.salmanfs.watcher.domain.RetentionPolicy;
import ca.salmanfs.watcher.domain.Run;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PruneDataTest {

  private final InMemory.Postings postings = new InMemory.Postings();
  private final InMemory.Outbox outbox = new InMemory.Outbox();
  private final InMemory.Runs runs = new InMemory.Runs();
  private final InMemory.MutableClock clock = new InMemory.MutableClock();

  @Test
  void removesOnlyDataPastItsRetention() {
    postings.upsert(posting("old"), clock.now());
    postings.markClosed(posting("old").key(), clock.now());
    postings.upsert(posting("open"), clock.now());
    outbox.add(
        OutboxEvent.of(
            UUID.randomUUID(), "email", new PostingChange.Created(posting("old")), clock.now()),
        null);
    outbox.markDelivered(1, 1, clock.now());
    outbox.add(
        OutboxEvent.of(
            UUID.randomUUID(), "email", new PostingChange.Created(posting("open")), clock.now()),
        null);
    runs.insert(Run.started(UUID.randomUUID(), clock.now(), "once"));

    clock.advance(Duration.ofDays(91));
    PruneData.Pruned pruned =
        new PruneData(postings, outbox, runs, RetentionPolicy.defaults(), clock).prune();

    assertThat(pruned).isEqualTo(new PruneData.Pruned(1, 1, 1));
    assertThat(postings.rows).containsOnlyKeys(posting("open").key());
    assertThat(outbox.rows)
        .singleElement()
        .satisfies(row -> assertThat(row.status).isEqualTo("PENDING"));
  }

  @Test
  void nothingToPrune() {
    assertThat(new PruneData(postings, outbox, runs, RetentionPolicy.defaults(), clock).prune())
        .isEqualTo(new PruneData.Pruned(0, 0, 0));
  }
}
