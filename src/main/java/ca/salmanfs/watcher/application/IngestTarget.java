package ca.salmanfs.watcher.application;

import ca.salmanfs.watcher.application.port.Clock;
import ca.salmanfs.watcher.application.port.CompanyBoardClient;
import ca.salmanfs.watcher.application.port.FetchResult;
import ca.salmanfs.watcher.application.port.Metrics;
import ca.salmanfs.watcher.application.port.OutboxEvent;
import ca.salmanfs.watcher.application.port.OutboxRepository;
import ca.salmanfs.watcher.application.port.PostingRepository;
import ca.salmanfs.watcher.application.port.Sink;
import ca.salmanfs.watcher.application.port.Tracer;
import ca.salmanfs.watcher.application.port.UnitOfWork;
import ca.salmanfs.watcher.application.port.Validators;
import ca.salmanfs.watcher.application.port.WatchTargetStateRepository;
import ca.salmanfs.watcher.domain.ChangeDetector;
import ca.salmanfs.watcher.domain.CompanyBoard;
import ca.salmanfs.watcher.domain.KnownPosting;
import ca.salmanfs.watcher.domain.Platform;
import ca.salmanfs.watcher.domain.Posting;
import ca.salmanfs.watcher.domain.PostingChange;
import ca.salmanfs.watcher.domain.PostingKey;
import java.time.Duration;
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
  private final Duration fullFetchInterval;
  private final Tracer tracer;
  private final Metrics metrics;

  /**
   * @param fullFetchInterval how long a "not modified" answer is trusted before the board is read
   *     in full again; zero turns conditional requests off
   */
  public IngestTarget(
      List<CompanyBoardClient> clients,
      PostingRepository postings,
      OutboxRepository outbox,
      WatchTargetStateRepository targetStates,
      UnitOfWork unitOfWork,
      List<Sink> sinks,
      Clock clock,
      Duration fullFetchInterval,
      Tracer tracer,
      Metrics metrics) {
    clients.forEach(client -> this.clients.put(client.platform(), client));
    this.postings = postings;
    this.outbox = outbox;
    this.targetStates = targetStates;
    this.unitOfWork = unitOfWork;
    this.sinks = List.copyOf(sinks);
    this.clock = clock;
    this.fullFetchInterval = fullFetchInterval;
    this.tracer = tracer;
    this.metrics = metrics;
  }

  public IngestTarget(
      List<CompanyBoardClient> clients,
      PostingRepository postings,
      OutboxRepository outbox,
      WatchTargetStateRepository targetStates,
      UnitOfWork unitOfWork,
      List<Sink> sinks,
      Clock clock) {
    this(
        clients,
        postings,
        outbox,
        targetStates,
        unitOfWork,
        sinks,
        clock,
        Duration.ofDays(1),
        Tracer.NOOP,
        Metrics.NOOP);
  }

  public TargetResult ingest(CompanyBoard board) {
    try (Tracer.Span span =
        tracer.start(
            "watcher.target",
            Map.of("board.platform", board.platform().id(), "board.token", board.token()),
            List.of())) {
      return ingestTraced(board, span);
    }
  }

  private TargetResult ingestTraced(CompanyBoard board, Tracer.Span span) {
    try {
      CompanyBoardClient client = clients.get(board.platform());
      if (client == null) {
        throw new IllegalStateException("No client is configured for " + board.platform().id());
      }
      // The fetch runs outside the transaction: no database connection is held during HTTP calls.
      FetchResult fetched = timedFetch(client, board);
      span.attribute("fetch.not_modified", fetched.notModified());
      if (fetched.notModified()) {
        return unitOfWork.inTransaction(() -> applyNotModified(board));
      }
      span.attribute("fetch.posting_count", fetched.postings().size());
      span.attribute("fetch.complete", fetched.complete());
      TargetResult result = unitOfWork.inTransaction(() -> apply(board, fetched, span));
      metrics.targetSucceeded(
          board.platform().id(), result.created(), result.updated(), result.closed());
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
      span.error(e);
      String error = describe(e);
      log.warn(
          "Target {} failed for this run; closure detection skipped: {}", board.targetKey(), error);
      metrics.targetFailed(board.platform().id());
      recordFailure(board, error);
      return TargetResult.failed(board, error);
    }
  }

  private FetchResult timedFetch(CompanyBoardClient client, CompanyBoard board) {
    Instant start = clock.now();
    Validators previous =
        fullFetchInterval.isPositive()
            ? targetStates.findValidators(board.targetKey(), start.minus(fullFetchInterval))
            : Validators.NONE;
    String outcome = "failure";
    try {
      FetchResult fetched = client.fetch(board, previous);
      outcome = fetched.notModified() ? "not_modified" : "success";
      return fetched;
    } finally {
      metrics.fetched(board.platform().id(), outcome, Duration.between(start, clock.now()));
    }
  }

  /** The board is exactly as it was after its last complete fetch: nothing to detect or close. */
  private TargetResult applyNotModified(CompanyBoard board) {
    Instant now = clock.now();
    postings.markOpenSeen(board.targetKey(), now);
    targetStates.recordNotModified(board.targetKey(), now);
    metrics.targetSucceeded(board.platform().id(), 0, 0, 0);
    log.info("Ingested {}: not modified since the last complete fetch", board.targetKey());
    return new TargetResult(board, true, 0, 0, 0, 0, true, null);
  }

  private TargetResult apply(CompanyBoard board, FetchResult fetched, Tracer.Span span) {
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
          OutboxEvent event = OutboxEvent.of(UUID.randomUUID(), sink.name(), change, now);
          // The creating run's traceparent travels with the row: dispatch may happen in a later
          // run, and the dispatch span links back to this trace (ADR 0008).
          outbox.add(event, tracer.currentTraceparent());
          span.event(
              "posting.change",
              Map.of(
                  "posting.key", change.key().value(),
                  "change.type", change.type(),
                  "event.id", event.eventId().toString(),
                  "sink", sink.name()));
        }
      }
    }

    postings.markSeen(
        board.targetKey(), fetched.postings().stream().map(Posting::key).distinct().toList(), now);
    if (fetched.complete()) {
      targetStates.recordComplete(board.targetKey(), now, fetched.validators());
    } else {
      targetStates.recordIncomplete(board.targetKey(), now);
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
