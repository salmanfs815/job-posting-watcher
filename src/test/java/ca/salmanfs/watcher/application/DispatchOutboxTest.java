package ca.salmanfs.watcher.application;

import static ca.salmanfs.watcher.domain.TestPostings.posting;
import static org.assertj.core.api.Assertions.assertThat;

import ca.salmanfs.watcher.application.port.DeliveryResult;
import ca.salmanfs.watcher.application.port.OutboxEntry;
import ca.salmanfs.watcher.application.port.OutboxEvent;
import ca.salmanfs.watcher.application.port.Sink;
import ca.salmanfs.watcher.domain.BackoffPolicy;
import ca.salmanfs.watcher.domain.PostingChange;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class DispatchOutboxTest {

  static final class ScriptedSink implements Sink {
    final int batchSize;
    Function<OutboxEntry, DeliveryResult> behaviour = entry -> DeliveryResult.delivered();
    RuntimeException toThrow;
    final List<Integer> batchSizes = new ArrayList<>();

    ScriptedSink(int batchSize) {
      this.batchSize = batchSize;
    }

    @Override
    public String name() {
      return "test";
    }

    @Override
    public boolean accepts(PostingChange change) {
      return true;
    }

    @Override
    public int maxBatchSize() {
      return batchSize;
    }

    @Override
    public Map<Long, DeliveryResult> deliver(List<OutboxEntry> entries) {
      batchSizes.add(entries.size());
      if (toThrow != null) {
        throw toThrow;
      }
      Map<Long, DeliveryResult> results = new HashMap<>();
      for (OutboxEntry entry : entries) {
        DeliveryResult result = behaviour.apply(entry);
        if (result != null) {
          results.put(entry.id(), result);
        }
      }
      return results;
    }
  }

  private final InMemory.Outbox outbox = new InMemory.Outbox();
  private final InMemory.MutableClock clock = new InMemory.MutableClock();
  private final BackoffPolicy backoff =
      new BackoffPolicy(Duration.ofSeconds(30), Duration.ofHours(1), 3, 0.0);

  private DispatchOutbox dispatcher(Sink sink) {
    return new DispatchOutbox(
        List.of(sink), outbox, new InMemory.Transactions(), backoff, clock, () -> 0.0);
  }

  private void addEvents(int count) {
    for (int i = 0; i < count; i++) {
      outbox.add(
          OutboxEvent.of(
              UUID.randomUUID(),
              "test",
              new PostingChange.Created(posting(String.valueOf(i))),
              clock.now()),
          "00-trace-span-01");
    }
  }

  @Test
  void deliversAllDueRowsInBatches() {
    addEvents(5);
    ScriptedSink sink = new ScriptedSink(2);

    DispatchSummary summary = dispatcher(sink).dispatch();

    assertThat(summary).isEqualTo(new DispatchSummary(5, 0, 0));
    assertThat(sink.batchSizes).containsExactly(2, 2, 1);
    assertThat(outbox.rows).allSatisfy(row -> assertThat(row.status).isEqualTo("DELIVERED"));
    assertThat(outbox.rows).allSatisfy(row -> assertThat(row.attempts).isEqualTo(1));
  }

  @Test
  void transientFailureSchedulesRetryWithBackoff() {
    addEvents(1);
    ScriptedSink sink = new ScriptedSink(10);
    sink.behaviour = entry -> DeliveryResult.retry("HTTP 503");

    DispatchSummary summary = dispatcher(sink).dispatch();

    InMemory.Outbox.Row row = outbox.rows.getFirst();
    assertThat(summary).isEqualTo(new DispatchSummary(0, 0, 1));
    assertThat(row.status).isEqualTo("PENDING");
    assertThat(row.attempts).isEqualTo(1);
    assertThat(row.lastError).isEqualTo("HTTP 503");
    assertThat(row.nextAttemptAt).isEqualTo(clock.now().plusSeconds(30));
  }

  @Test
  void retryAfterLongerThanBackoffWins() {
    addEvents(1);
    ScriptedSink sink = new ScriptedSink(10);
    sink.behaviour = entry -> new DeliveryResult.Retry("HTTP 429", Duration.ofMinutes(5));

    dispatcher(sink).dispatch();

    assertThat(outbox.rows.getFirst().nextAttemptAt).isEqualTo(clock.now().plusSeconds(300));
  }

  @Test
  void rowFailsAfterMaxAttempts() {
    addEvents(1);
    ScriptedSink sink = new ScriptedSink(10);
    sink.behaviour = entry -> DeliveryResult.retry("timeout");
    DispatchOutbox dispatcher = dispatcher(sink);

    dispatcher.dispatch();
    clock.advance(Duration.ofHours(2));
    dispatcher.dispatch();
    clock.advance(Duration.ofHours(2));
    DispatchSummary last = dispatcher.dispatch();

    InMemory.Outbox.Row row = outbox.rows.getFirst();
    assertThat(last).isEqualTo(new DispatchSummary(0, 1, 0));
    assertThat(row.status).isEqualTo("FAILED");
    assertThat(row.attempts).isEqualTo(3);
  }

  @Test
  void rejectedRowFailsImmediately() {
    addEvents(2);
    ScriptedSink sink = new ScriptedSink(10);
    sink.behaviour =
        entry ->
            entry.id() == 1 ? DeliveryResult.rejected("bad title") : DeliveryResult.delivered();

    DispatchSummary summary = dispatcher(sink).dispatch();

    assertThat(summary).isEqualTo(new DispatchSummary(1, 1, 0));
    assertThat(outbox.row(1).status).isEqualTo("FAILED");
    assertThat(outbox.row(1).lastError).isEqualTo("bad title");
  }

  @Test
  void missingResultAndThrownExceptionAreRetried() {
    addEvents(1);
    ScriptedSink silent = new ScriptedSink(10);
    silent.behaviour = entry -> null;
    dispatcher(silent).dispatch();
    assertThat(outbox.rows.getFirst().lastError).contains("no result");

    clock.advance(Duration.ofHours(1));
    ScriptedSink throwing = new ScriptedSink(10);
    throwing.toThrow = new IllegalStateException("boom");
    DispatchSummary summary = dispatcher(throwing).dispatch();

    assertThat(summary).isEqualTo(new DispatchSummary(0, 0, 1));
    assertThat(outbox.rows.getFirst().lastError).contains("boom");
  }

  @Test
  void rowsNotYetDueAreLeftAlone() {
    addEvents(1);
    ScriptedSink failing = new ScriptedSink(10);
    failing.behaviour = entry -> DeliveryResult.retry("down");
    dispatcher(failing).dispatch();

    ScriptedSink healthy = new ScriptedSink(10);
    DispatchSummary summary = dispatcher(healthy).dispatch();

    assertThat(summary).isEqualTo(new DispatchSummary(0, 0, 0));
    assertThat(healthy.batchSizes).isEmpty();
  }
}
