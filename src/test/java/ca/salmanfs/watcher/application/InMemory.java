package ca.salmanfs.watcher.application;

import ca.salmanfs.watcher.application.port.Clock;
import ca.salmanfs.watcher.application.port.OutboxEntry;
import ca.salmanfs.watcher.application.port.OutboxEvent;
import ca.salmanfs.watcher.application.port.OutboxRepository;
import ca.salmanfs.watcher.application.port.PostingRepository;
import ca.salmanfs.watcher.application.port.RunLock;
import ca.salmanfs.watcher.application.port.RunRepository;
import ca.salmanfs.watcher.application.port.UnitOfWork;
import ca.salmanfs.watcher.application.port.Validators;
import ca.salmanfs.watcher.application.port.WatchTargetStateRepository;
import ca.salmanfs.watcher.domain.KnownPosting;
import ca.salmanfs.watcher.domain.Posting;
import ca.salmanfs.watcher.domain.PostingKey;
import ca.salmanfs.watcher.domain.Run;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/** In-memory implementations of the ports, for fast use-case tests. */
final class InMemory {

  private InMemory() {}

  static final class MutableClock implements Clock {
    Instant now = Instant.parse("2026-11-09T12:00:00Z");

    @Override
    public Instant now() {
      return now;
    }

    void advance(Duration duration) {
      now = now.plus(duration);
    }
  }

  static final class Transactions implements UnitOfWork {
    int count;

    @Override
    public <T> T inTransaction(Supplier<T> work) {
      count++;
      return work.get();
    }
  }

  static final class Postings implements PostingRepository {
    record Row(Posting posting, Instant lastSeenAt, Instant closedAt) {}

    final Map<PostingKey, Row> rows = new LinkedHashMap<>();

    @Override
    public Map<PostingKey, KnownPosting> findKnownByTarget(String targetKey) {
      Map<PostingKey, KnownPosting> known = new HashMap<>();
      rows.forEach((key, row) -> {
        if (key.targetKey().equals(targetKey)) {
          known.put(
              key, new KnownPosting(key, row.posting().contentHash(), row.closedAt() != null));
        }
      });
      return known;
    }

    @Override
    public void upsert(Posting posting, Instant seenAt) {
      rows.put(posting.key(), new Row(posting, seenAt, null));
    }

    @Override
    public void markClosed(PostingKey key, Instant closedAt) {
      Row row = rows.get(key);
      rows.put(key, new Row(row.posting(), row.lastSeenAt(), closedAt));
    }

    @Override
    public void markSeen(String targetKey, Collection<PostingKey> keys, Instant seenAt) {
      keys.forEach(key -> {
        Row row = rows.get(key);
        rows.put(key, new Row(row.posting(), seenAt, row.closedAt()));
      });
    }

    @Override
    public void markOpenSeen(String targetKey, Instant seenAt) {
      rows.replaceAll((key, row) ->
          key.targetKey().equals(targetKey) && row.closedAt() == null
              ? new Row(row.posting(), seenAt, null)
              : row);
    }

    @Override
    public int deleteClosedBefore(Instant cutoff) {
      int before = rows.size();
      rows.values().removeIf(row -> row.closedAt() != null && row.closedAt().isBefore(cutoff));
      return before - rows.size();
    }

    boolean isClosed(PostingKey key) {
      return rows.get(key).closedAt() != null;
    }
  }

  static class Outbox implements OutboxRepository {
    static final class Row {
      final long id;
      final OutboxEvent event;
      String status = "PENDING";
      int attempts;
      Instant nextAttemptAt;
      String lastError;
      Instant deliveredAt;
      final String traceContext;

      Row(long id, OutboxEvent event, String traceContext) {
        this.id = id;
        this.event = event;
        this.nextAttemptAt = event.occurredAt();
        this.traceContext = traceContext;
      }
    }

    final List<Row> rows = new ArrayList<>();
    private long nextId = 1;

    @Override
    public void add(OutboxEvent event, String traceContext) {
      rows.add(new Row(nextId++, event, traceContext));
    }

    @Override
    public List<OutboxEntry> claimDue(String sink, Instant now, int limit) {
      return rows.stream()
          .filter(row -> row.event.sink().equals(sink))
          .filter(row -> row.status.equals("PENDING") && !row.nextAttemptAt.isAfter(now))
          .limit(limit)
          .map(row ->
              new OutboxEntry(
                  row.id, row.event, row.attempts, row.traceContext, row.event.occurredAt()))
          .toList();
    }

    Row row(long id) {
      return rows.stream().filter(row -> row.id == id).findFirst().orElseThrow();
    }

    @Override
    public void markDelivered(long id, int attempts, Instant deliveredAt) {
      Row row = row(id);
      row.status = "DELIVERED";
      row.attempts = attempts;
      row.deliveredAt = deliveredAt;
      row.lastError = null;
    }

    @Override
    public void markForRetry(long id, int attempts, Instant nextAttemptAt, String error) {
      Row row = row(id);
      row.attempts = attempts;
      row.nextAttemptAt = nextAttemptAt;
      row.lastError = error;
    }

    @Override
    public void markSuppressed(long id, int attempts, Instant suppressedAt, String reason) {
      Row row = row(id);
      row.status = "SUPPRESSED";
      row.attempts = attempts;
      row.deliveredAt = suppressedAt;
      row.lastError = reason;
    }

    @Override
    public void markFailed(long id, int attempts, String error) {
      Row row = row(id);
      row.status = "FAILED";
      row.attempts = attempts;
      row.lastError = error;
    }

    @Override
    public int countPending() {
      return (int) rows.stream().filter(row -> row.status.equals("PENDING")).count();
    }

    @Override
    public int deleteDeliveredBefore(Instant cutoff) {
      int before = rows.size();
      rows.removeIf(row -> row.status.equals("DELIVERED") && row.deliveredAt.isBefore(cutoff));
      return before - rows.size();
    }

    List<Row> forSink(String sink) {
      return rows.stream().filter(row -> row.event.sink().equals(sink)).toList();
    }
  }

  static final class Runs implements RunRepository {
    final Map<java.util.UUID, Run> runs = new LinkedHashMap<>();
    List<Instant> deleteCutoffs = new ArrayList<>();

    @Override
    public void insert(Run run) {
      runs.put(run.id(), run);
    }

    @Override
    public void update(Run run) {
      runs.put(run.id(), run);
    }

    @Override
    public int deleteStartedBefore(Instant cutoff) {
      deleteCutoffs.add(cutoff);
      int before = runs.size();
      runs.values().removeIf(run -> run.startedAt().isBefore(cutoff));
      return before - runs.size();
    }
  }

  static final class TargetStates implements WatchTargetStateRepository {
    final Map<String, Integer> consecutiveFailures = new HashMap<>();
    final Map<String, String> lastErrors = new HashMap<>();
    final Map<String, Validators> validators = new HashMap<>();
    final Map<String, Instant> fullFetchAt = new HashMap<>();

    @Override
    public Validators findValidators(String targetKey, Instant notBefore) {
      Instant at = fullFetchAt.get(targetKey);
      return at == null || at.isBefore(notBefore) ? Validators.NONE : validators.get(targetKey);
    }

    @Override
    public void recordComplete(String targetKey, Instant at, Validators sent) {
      recordNotModified(targetKey, at);
      validators.put(targetKey, sent);
      fullFetchAt.put(targetKey, at);
    }

    @Override
    public void recordIncomplete(String targetKey, Instant at) {
      recordNotModified(targetKey, at);
      validators.remove(targetKey);
      fullFetchAt.remove(targetKey);
    }

    @Override
    public void recordNotModified(String targetKey, Instant at) {
      consecutiveFailures.put(targetKey, 0);
      lastErrors.remove(targetKey);
    }

    @Override
    public void recordFailure(String targetKey, Instant at, String error) {
      consecutiveFailures.merge(targetKey, 1, Integer::sum);
      lastErrors.put(targetKey, error);
    }
  }

  static final class Lock implements RunLock {
    boolean held;
    int releases;

    @Override
    public Optional<Held> tryAcquire() {
      if (held) {
        return Optional.empty();
      }
      held = true;
      return Optional.of(() -> {
        held = false;
        releases++;
      });
    }
  }
}
