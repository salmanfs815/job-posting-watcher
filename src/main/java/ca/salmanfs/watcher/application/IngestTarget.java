package ca.salmanfs.watcher.application;

import ca.salmanfs.watcher.application.port.Clock;
import ca.salmanfs.watcher.application.port.CompanyBoardClient;
import ca.salmanfs.watcher.application.port.FetchResult;
import ca.salmanfs.watcher.application.port.OutboxEvent;
import ca.salmanfs.watcher.application.port.OutboxRepository;
import ca.salmanfs.watcher.application.port.PostingRepository;
import ca.salmanfs.watcher.application.port.Sink;
import ca.salmanfs.watcher.application.port.UnitOfWork;
import ca.salmanfs.watcher.application.port.WatchTargetStateRepository;
import ca.salmanfs.watcher.domain.ChangeDetector;
import ca.salmanfs.watcher.domain.CompanyBoard;
import ca.salmanfs.watcher.domain.KnownPosting;
import ca.salmanfs.watcher.domain.Platform;
import ca.salmanfs.watcher.domain.Posting;
import ca.salmanfs.watcher.domain.PostingChange;
import ca.salmanfs.watcher.domain.PostingKey;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Ingests one company board in isolation: fetch it, detect changes against what is known, and
 * persist the changes together with their outbox rows in a single transaction.
 *
 * <p>Nothing here throws for a problem with one board. A failure is recorded against the target and
 * reported in the result, so the other targets of the run are unaffected.
 */
public final class IngestTarget {

  private static final Logger log = LoggerFactory.getLogger(IngestTarget.class);
  private static final int MAX_ERROR_LENGTH = 500;

  private final Map<Platform, CompanyBoardClient> clients = new EnumMap<>(Platform.class);
  private final PostingRepository postings;
  private final OutboxRepository outbox;
  private final WatchTargetStateRepository targetStates;
  private final UnitOfWork unitOfWork;
  private final List<Sink> sinks;
  private final Clock clock;

  public IngestTarget(
      List<CompanyBoardClient> clients,
      PostingRepository postings,
      OutboxRepository outbox,
      WatchTargetStateRepository targetStates,
      UnitOfWork unitOfWork,
      List<Sink> sinks,
      Clock clock) {
    clients.forEach(client -> this.clients.put(client.platform(), client));
    this.postings = postings;
    this.outbox = outbox;
    this.targetStates = targetStates;
    this.unitOfWork = unitOfWork;
    this.sinks = List.copyOf(sinks);
    this.clock = clock;
  }

  public TargetResult ingest(CompanyBoard board) {
    try {
      CompanyBoardClient client = clients.get(board.platform());
      if (client == null) {
        throw new IllegalStateException("No client is configured for " + board.platform().id());
      }
      // The fetch runs outside the transaction: no database connection is held during HTTP calls.
      FetchResult fetched = client.fetch(board);
      TargetResult result = unitOfWork.inTransaction(() -> apply(board, fetched));
      log.info(
          "Ingested {}: fetched={} created={} updated={} closed={} closureChecked={}",
          board.targetKey(),
          result.fetched(),
          result.created(),
          result.updated(),
          result.closed(),
          result.closureChecked());
      return result;
    } catch (RuntimeException e) {
      String error = describe(e);
      log.warn(
          "Target {} failed for this run; closure detection skipped: {}", board.targetKey(), error);
      recordFailure(board, error);
      return TargetResult.failed(board, error);
    }
  }

  private TargetResult apply(CompanyBoard board, FetchResult fetched) {
    Instant now = clock.now();
    Map<PostingKey, KnownPosting> known = postings.findKnownByTarget(board.targetKey());
    List<PostingChange> changes =
        ChangeDetector.detect(known, fetched.postings(), fetched.complete());

    int created = 0;
    int updated = 0;
    int closed = 0;
    for (PostingChange change : changes) {
      switch (change) {
        case PostingChange.Created c -> {
          postings.upsert(c.posting(), now);
          created++;
        }
        case PostingChange.Updated u -> {
          postings.upsert(u.posting(), now);
          updated++;
        }
        case PostingChange.Closed c -> {
          postings.markClosed(c.key(), now);
          closed++;
        }
      }
      for (Sink sink : sinks) {
        if (sink.accepts(change)) {
          outbox.add(OutboxEvent.of(UUID.randomUUID(), sink.name(), change, now), null);
        }
      }
    }

    postings.markSeen(
        board.targetKey(), fetched.postings().stream().map(Posting::key).distinct().toList(), now);
    targetStates.recordSuccess(board.targetKey(), now, fetched.etag(), fetched.lastModified());
    if (!fetched.complete()) {
      log.warn(
          "Fetch of {} was incomplete; closure detection skipped for this run", board.targetKey());
    }
    return new TargetResult(
        board, true, fetched.postings().size(), created, updated, closed, fetched.complete(), null);
  }

  private void recordFailure(CompanyBoard board, String error) {
    try {
      targetStates.recordFailure(board.targetKey(), clock.now(), error);
    } catch (RuntimeException e) {
      log.warn("Could not record the failure of {}: {}", board.targetKey(), describe(e));
    }
  }

  static String describe(Throwable error) {
    String message = error.getMessage();
    String text =
        message == null || message.isBlank()
            ? error.getClass().getSimpleName()
            : error.getClass().getSimpleName() + ": " + message;
    return text.length() > MAX_ERROR_LENGTH ? text.substring(0, MAX_ERROR_LENGTH) : text;
  }
}
