package ca.salmanfs.watcher.application;

import static ca.salmanfs.watcher.domain.TestPostings.posting;
import static org.assertj.core.api.Assertions.assertThat;

import ca.salmanfs.watcher.application.port.BoardFetchException;
import ca.salmanfs.watcher.application.port.CompanyBoardClient;
import ca.salmanfs.watcher.application.port.FetchResult;
import ca.salmanfs.watcher.application.port.Metrics;
import ca.salmanfs.watcher.application.port.Tracer;
import ca.salmanfs.watcher.application.port.Validators;
import ca.salmanfs.watcher.domain.BackoffPolicy;
import ca.salmanfs.watcher.domain.CompanyBoard;
import ca.salmanfs.watcher.domain.Platform;
import ca.salmanfs.watcher.domain.PostingChange;
import ca.salmanfs.watcher.domain.RetentionPolicy;
import ca.salmanfs.watcher.domain.Run;
import ca.salmanfs.watcher.domain.RunStatus;
import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

class RunWatcherTest {

  private static final CompanyBoard GOOD = CompanyBoard.of(Platform.GREENHOUSE, "good");
  private static final CompanyBoard BAD = CompanyBoard.of(Platform.GREENHOUSE, "bad");

  private final InMemory.Postings postings = new InMemory.Postings();
  private final InMemory.Outbox outbox = new InMemory.Outbox();
  private final InMemory.Runs runs = new InMemory.Runs();
  private final InMemory.Lock lock = new InMemory.Lock();
  private final InMemory.MutableClock clock = new InMemory.MutableClock();
  private final DispatchOutboxTest.ScriptedSink sink = new DispatchOutboxTest.ScriptedSink(100);

  private final CompanyBoardClient client =
      new CompanyBoardClient() {
        @Override
        public Platform platform() {
          return Platform.GREENHOUSE;
        }

        @Override
        public FetchResult fetch(CompanyBoard board, Validators previous) {
          if (board.equals(BAD)) {
            throw new BoardFetchException("HTTP 500");
          }
          return FetchResult.complete(
              List.of(
                  ca.salmanfs.watcher.domain.Posting.builder(board.keyFor("1"))
                      .title("Backend Engineer")
                      .build()));
        }
      };

  /** Metric calls as readable lines, in order. */
  private final List<String> recorded = new java.util.ArrayList<>();

  private final Metrics metrics =
      new Metrics() {
        @Override
        public void targetSucceeded(String source, int created, int updated, int closed) {
          recorded.add("ok " + source + " " + created + "/" + updated + "/" + closed);
        }

        @Override
        public void targetFailed(String source) {
          recorded.add("failed " + source);
        }

        @Override
        public void fetched(String source, String outcome, Duration duration) {
          recorded.add("fetched " + source + " " + outcome);
        }

        @Override
        public void dispatched(
            String sink, int delivered, int failed, int retrying, int suppressed) {
          recorded.add("dispatched " + sink + " " + delivered + "/" + failed);
        }

        @Override
        public void runFinished(String status, Duration duration) {
          recorded.add("finished " + status);
        }
      };

  private RunWatcher watcher(Supplier<List<CompanyBoard>> targets) {
    InMemory.Transactions transactions = new InMemory.Transactions();
    IngestTarget ingest =
        new IngestTarget(
            List.of(client),
            postings,
            outbox,
            new InMemory.TargetStates(),
            transactions,
            List.of(sink),
            clock,
            Duration.ofDays(1),
            Tracer.NOOP,
            metrics);
    DispatchOutbox dispatch =
        new DispatchOutbox(
            List.of(sink),
            outbox,
            transactions,
            new BackoffPolicy(Duration.ofSeconds(30), Duration.ofHours(1), 8, 0),
            clock,
            () -> 0.0,
            Tracer.NOOP,
            metrics);
    PruneData prune = new PruneData(postings, outbox, runs, RetentionPolicy.defaults(), clock);
    return new RunWatcher(
        lock, targets::get, ingest, dispatch, prune, runs, outbox, clock, Tracer.NOOP, metrics);
  }

  @Test
  void failingTargetDoesNotStopOthers() {
    Run run = watcher(() -> List.of(BAD, GOOD, GOOD)).run("once");

    assertThat(run.status()).isEqualTo(RunStatus.PARTIAL);
    assertThat(run.targetsAttempted()).isEqualTo(2); // duplicates are collapsed
    assertThat(run.targetsSucceeded()).isEqualTo(1);
    assertThat(run.targetsFailed()).isEqualTo(1);
    assertThat(run.postingsCreated()).isEqualTo(1);
    assertThat(run.outboxDelivered()).isEqualTo(1);
    assertThat(runs.runs.get(run.id())).isEqualTo(run);
    assertThat(lock.releases).isEqualTo(1);
    assertThat(recorded)
        .containsExactly(
            "fetched greenhouse failure",
            "failed greenhouse",
            "fetched greenhouse success",
            "ok greenhouse 1/0/0",
            "dispatched test 1/0",
            "finished partial");
  }

  @Test
  void secondRunFindsNothingNew() {
    RunWatcher watcher = watcher(() -> List.of(GOOD));
    watcher.run("once");

    Run second = watcher.run("once");

    assertThat(second.status()).isEqualTo(RunStatus.SUCCEEDED);
    assertThat(second.postingsCreated()).isZero();
    assertThat(second.outboxDelivered()).isZero();
  }

  @Test
  void targetSourceFailureStillDispatchesPendingRows() {
    outbox.add(
        ca.salmanfs.watcher.application.port.OutboxEvent.of(
            java.util.UUID.randomUUID(),
            "test",
            new PostingChange.Created(posting("old")),
            clock.now()),
        null);

    Run run =
        watcher(
                () -> {
                  throw new IllegalStateException("assistant unreachable");
                })
            .run("once");

    assertThat(run.status()).isEqualTo(RunStatus.FAILED);
    assertThat(run.outboxDelivered()).isEqualTo(1);
  }

  @Test
  void dispatchFailureMarksRunFailed() {
    // The database fails while claiming rows: outside any sink, so the run itself fails.
    InMemory.Outbox broken =
        new InMemory.Outbox() {
          @Override
          public java.util.List<ca.salmanfs.watcher.application.port.OutboxEntry> claimDue(
              String sinkName, java.time.Instant now, int limit) {
            throw new IllegalStateException("connection refused");
          }

          @Override
          public int countPending() {
            throw new IllegalStateException("connection refused");
          }
        };
    InMemory.Transactions transactions = new InMemory.Transactions();
    RunWatcher watcher =
        new RunWatcher(
            lock,
            List::of,
            new IngestTarget(
                List.of(client),
                postings,
                broken,
                new InMemory.TargetStates(),
                transactions,
                List.of(sink),
                clock),
            new DispatchOutbox(
                List.of(sink),
                broken,
                transactions,
                new BackoffPolicy(Duration.ofSeconds(1), Duration.ofSeconds(1), 1, 0),
                clock,
                () -> 0.0),
            new PruneData(postings, broken, runs, RetentionPolicy.defaults(), clock),
            runs,
            broken,
            clock);

    Run run = watcher.run("once");

    assertThat(run.status()).isEqualTo(RunStatus.FAILED);
  }

  @Test
  void overlappingRunIsSkipped() {
    lock.held = true;

    Run run = watcher(() -> List.of(GOOD)).run("scheduled");

    assertThat(run.status()).isEqualTo(RunStatus.SKIPPED);
    assertThat(runs.runs).isEmpty();
  }

  @Test
  void pruneRunsAtTheEndOfEachRun() {
    watcher(List::of).run("once");

    assertThat(runs.deleteCutoffs).containsExactly(clock.now().minus(Duration.ofDays(90)));
  }
}
