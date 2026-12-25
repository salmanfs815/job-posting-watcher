package ca.salmanfs.watcher.application;

import static ca.salmanfs.watcher.domain.TestPostings.ACME;
import static ca.salmanfs.watcher.domain.TestPostings.posting;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ca.salmanfs.watcher.application.port.BoardFetchException;
import ca.salmanfs.watcher.application.port.CompanyBoardClient;
import ca.salmanfs.watcher.application.port.DeliveryResult;
import ca.salmanfs.watcher.application.port.FetchResult;
import ca.salmanfs.watcher.application.port.OutboxEntry;
import ca.salmanfs.watcher.application.port.Sink;
import ca.salmanfs.watcher.application.port.Validators;
import ca.salmanfs.watcher.domain.CompanyBoard;
import ca.salmanfs.watcher.domain.Platform;
import ca.salmanfs.watcher.domain.PostingChange;
import ca.salmanfs.watcher.domain.TestPostings;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

class IngestTargetTest {

  static final class ScriptedClient implements CompanyBoardClient {
    final Deque<Object> responses = new ArrayDeque<>();
    final List<Validators> sent = new java.util.ArrayList<>();

    @Override
    public Platform platform() {
      return Platform.GREENHOUSE;
    }

    @Override
    public FetchResult fetch(CompanyBoard board, Validators previous) {
      sent.add(previous);
      Object next = responses.removeFirst();
      if (next instanceof RuntimeException error) {
        throw error;
      }
      return (FetchResult) next;
    }
  }

  record TestSink(String name, Predicate<PostingChange> filter) implements Sink {
    @Override
    public boolean accepts(PostingChange change) {
      return filter.test(change);
    }

    @Override
    public int maxBatchSize() {
      return 100;
    }

    @Override
    public Map<Long, DeliveryResult> deliver(List<OutboxEntry> entries) {
      return Map.of();
    }
  }

  private static final Validators ETAG = new Validators("\"etag\"", null);

  private final ScriptedClient client = new ScriptedClient();
  private final InMemory.Postings postings = new InMemory.Postings();
  private final InMemory.Outbox outbox = new InMemory.Outbox();
  private final InMemory.TargetStates states = new InMemory.TargetStates();
  private final InMemory.Transactions transactions = new InMemory.Transactions();
  private final InMemory.MutableClock clock = new InMemory.MutableClock();

  private final IngestTarget ingest =
      new IngestTarget(
          List.of(client),
          postings,
          outbox,
          states,
          transactions,
          List.of(
              new TestSink("all", change -> true),
              new TestSink("created", change -> change instanceof PostingChange.Created)),
          clock);

  @Test
  void createsUpdatesAndClosesWithOutboxRowsPerSink() {
    client.responses.add(FetchResult.complete(List.of(posting("1"), posting("2"))));
    client.responses.add(
        FetchResult.complete(
            List.of(TestPostings.posting("1", "Senior Backend Engineer").build(), posting("3"))));

    TargetResult first = ingest.ingest(ACME);
    TargetResult second = ingest.ingest(ACME);

    assertThat(first)
        .extracting(TargetResult::success, TargetResult::fetched, TargetResult::created)
        .containsExactly(true, 2, 2);
    assertThat(second)
        .extracting(
            TargetResult::created,
            TargetResult::updated,
            TargetResult::closed,
            TargetResult::closureChecked)
        .containsExactly(1, 1, 1, true);
    assertThat(postings.isClosed(posting("2").key())).isTrue();

    assertThat(outbox.forSink("all"))
        .extracting(row -> row.event.type())
        .containsExactly(
            "posting.created",
            "posting.created",
            "posting.updated",
            "posting.created",
            "posting.closed");
    assertThat(outbox.forSink("created")).hasSize(3);
    assertThat(outbox.rows).extracting(row -> row.event.eventId()).doesNotHaveDuplicates();
    assertThat(transactions.count).isEqualTo(2);
    assertThat(states.consecutiveFailures).containsEntry("greenhouse:acme", 0);
  }

  @Test
  void incompleteFetchSkipsClosureDetection() {
    client.responses.add(FetchResult.complete(List.of(posting("1"), posting("2"))));
    client.responses.add(new FetchResult(List.of(posting("1")), false, ETAG));
    ingest.ingest(ACME);

    TargetResult result = ingest.ingest(ACME);

    assertThat(result.closureChecked()).isFalse();
    assertThat(result.closed()).isZero();
    assertThat(postings.isClosed(posting("2").key())).isFalse();
    assertThat(states.validators).as("a 304 must never refer to this listing").isEmpty();
  }

  @Test
  void notModifiedClosesNothingAndEmitsNothing() {
    client.responses.add(new FetchResult(List.of(posting("1"), posting("2")), true, ETAG));
    client.responses.add(FetchResult.unchanged());
    ingest.ingest(ACME);
    int queued = outbox.rows.size();
    clock.advance(Duration.ofHours(3));

    TargetResult result = ingest.ingest(ACME);

    assertThat(client.sent).containsExactly(Validators.NONE, ETAG);
    assertThat(result.success()).isTrue();
    assertThat(result.closed()).isZero();
    assertThat(outbox.rows).hasSize(queued);
    assertThat(postings.rows.values())
        .hasSize(2)
        .allSatisfy(row -> {
          assertThat(row.closedAt()).isNull();
          assertThat(row.lastSeenAt()).isEqualTo(clock.now());
        });
  }

  @Test
  void boardIsReadInFullAgainAfterTheInterval() {
    client.responses.add(new FetchResult(List.of(posting("1")), true, ETAG));
    client.responses.add(FetchResult.unchanged());
    client.responses.add(new FetchResult(List.of(), true, ETAG));
    ingest.ingest(ACME);
    clock.advance(Duration.ofHours(23));
    ingest.ingest(ACME);
    clock.advance(Duration.ofHours(2));

    TargetResult result = ingest.ingest(ACME);

    assertThat(client.sent)
        .as("a 304 does not extend the interval")
        .containsExactly(Validators.NONE, ETAG, Validators.NONE);
    assertThat(result.closed()).as("a listing that really is empty still closes").isEqualTo(1);
  }

  @Test
  void notModifiedCannotBeReadAsAnEmptyListing() {
    assertThatThrownBy(() -> FetchResult.unchanged().postings())
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void fetchFailureIsIsolatedAndRecorded() {
    client.responses.add(FetchResult.complete(List.of(posting("1"))));
    client.responses.add(new BoardFetchException("HTTP 500"));
    ingest.ingest(ACME);

    TargetResult result = ingest.ingest(ACME);

    assertThat(result.success()).isFalse();
    assertThat(result.error()).contains("HTTP 500");
    assertThat(postings.isClosed(posting("1").key())).isFalse();
    assertThat(states.consecutiveFailures).containsEntry("greenhouse:acme", 1);
    assertThat(states.lastErrors.get("greenhouse:acme")).contains("BoardFetchException");
  }

  @Test
  void boardWithoutClientFails() {
    TargetResult result = ingest.ingest(CompanyBoard.of(Platform.ASHBY, "acme"));

    assertThat(result.success()).isFalse();
    assertThat(result.error()).contains("No client is configured for ashby");
  }

  @Test
  void describeTruncatesLongMessages() {
    assertThat(IngestTarget.describe(new RuntimeException("x".repeat(2_000)))).hasSize(500);
    assertThat(IngestTarget.describe(new IllegalStateException()))
        .isEqualTo("IllegalStateException");
  }
}
