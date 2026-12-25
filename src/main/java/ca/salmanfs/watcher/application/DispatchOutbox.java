package ca.salmanfs.watcher.application;

import ca.salmanfs.watcher.application.port.Clock;
import ca.salmanfs.watcher.application.port.DeliveryResult;
import ca.salmanfs.watcher.application.port.Metrics;
import ca.salmanfs.watcher.application.port.OutboxEntry;
import ca.salmanfs.watcher.application.port.OutboxRepository;
import ca.salmanfs.watcher.application.port.Sink;
import ca.salmanfs.watcher.application.port.Tracer;
import ca.salmanfs.watcher.application.port.UnitOfWork;
import ca.salmanfs.watcher.domain.BackoffPolicy;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Delivers due outbox rows to their sinks.
 *
 * <p>Each batch is claimed, delivered and marked inside one transaction, so the row locks taken by
 * {@code FOR UPDATE SKIP LOCKED} are held until the outcome is recorded. If the process dies
 * mid-delivery the transaction rolls back and the rows are simply still pending: delivery is
 * at-least-once, and receivers de-duplicate on the event id.
 */
public final class DispatchOutbox {

  private static final Logger log = LoggerFactory.getLogger(DispatchOutbox.class);

  private final List<Sink> sinks;
  private final OutboxRepository outbox;
  private final UnitOfWork unitOfWork;
  private final BackoffPolicy backoff;
  private final Clock clock;
  private final DoubleSupplier random;
  private final Tracer tracer;
  private final Metrics metrics;

  public DispatchOutbox(
      List<Sink> sinks,
      OutboxRepository outbox,
      UnitOfWork unitOfWork,
      BackoffPolicy backoff,
      Clock clock,
      DoubleSupplier random,
      Tracer tracer,
      Metrics metrics) {
    this.sinks = List.copyOf(sinks);
    this.outbox = outbox;
    this.unitOfWork = unitOfWork;
    this.backoff = backoff;
    this.clock = clock;
    this.random = random;
    this.tracer = tracer;
    this.metrics = metrics;
  }

  public DispatchOutbox(
      List<Sink> sinks,
      OutboxRepository outbox,
      UnitOfWork unitOfWork,
      BackoffPolicy backoff,
      Clock clock,
      DoubleSupplier random) {
    this(sinks, outbox, unitOfWork, backoff, clock, random, Tracer.NOOP, Metrics.NOOP);
  }

  public DispatchSummary dispatch() {
    DispatchSummary total = DispatchSummary.NONE;
    for (Sink sink : sinks) {
      DispatchSummary perSink = DispatchSummary.NONE;
      int claimed;
      do {
        Batch batch = unitOfWork.inTransaction(() -> dispatchBatch(sink));
        perSink = perSink.plus(batch.summary());
        claimed = batch.claimed();
        // Rows that failed transiently now have a future next_attempt_at, so they are not claimed
        // again in this pass and the loop always terminates.
      } while (claimed > 0 && claimed == sink.maxBatchSize());
      metrics.dispatched(
          sink.name(),
          perSink.delivered(),
          perSink.failed(),
          perSink.retrying(),
          perSink.suppressed());
      total = total.plus(perSink);
    }
    return total;
  }

  private Batch dispatchBatch(Sink sink) {
    Instant now = clock.now();
    List<OutboxEntry> entries = outbox.claimDue(sink.name(), now, sink.maxBatchSize());
    if (entries.isEmpty()) {
      return new Batch(0, DispatchSummary.NONE);
    }

    // One span per dispatch batch, linked to the traces of the runs that created the rows: the
    // outbox breaks the trace in time, links reconnect it (ADR 0008).
    List<String> links =
        entries.stream()
            .map(OutboxEntry::traceContext)
            .filter(java.util.Objects::nonNull)
            .distinct()
            .toList();
    try (Tracer.Span span =
        tracer.start(
            "watcher.dispatch",
            Map.of("sink", sink.name(), "dispatch.batch_size", Integer.toString(entries.size())),
            links)) {
      return dispatchTraced(sink, entries, now, span);
    }
  }

  private Batch dispatchTraced(
      Sink sink, List<OutboxEntry> entries, Instant now, Tracer.Span span) {
    Map<Long, DeliveryResult> results;
    String missingResult = "Sink returned no result for this event";
    try {
      results = sink.deliver(entries);
    } catch (RuntimeException e) {
      log.warn("Sink {} threw while delivering {} events", sink.name(), entries.size(), e);
      results = Map.of();
      missingResult = IngestTarget.describe(e);
    }

    DispatchSummary summary = DispatchSummary.NONE;
    for (OutboxEntry entry : entries) {
      DeliveryResult result = results.getOrDefault(entry.id(), DeliveryResult.retry(missingResult));
      summary = summary.plus(apply(sink, entry, result, now));
    }
    return new Batch(entries.size(), summary);
  }

  private DispatchSummary apply(Sink sink, OutboxEntry entry, DeliveryResult result, Instant now) {
    int attempts = entry.attempts() + 1;
    return switch (result) {
      case DeliveryResult.Delivered delivered -> {
        outbox.markDelivered(entry.id(), attempts, now);
        yield new DispatchSummary(1, 0, 0);
      }
      case DeliveryResult.Suppressed suppressed -> {
        outbox.markSuppressed(entry.id(), attempts, now, suppressed.reason());
        log.info(
            "Outbox event suppressed for sink {}: event={} posting={} reason={}",
            sink.name(),
            entry.event().eventId(),
            entry.event().key(),
            suppressed.reason());
        yield new DispatchSummary(0, 0, 0, 1);
      }
      case DeliveryResult.Rejected rejected -> {
        outbox.markFailed(entry.id(), attempts, rejected.error());
        logFailed(sink, entry, attempts, "rejected: " + rejected.error());
        yield new DispatchSummary(0, 1, 0);
      }
      case DeliveryResult.Retry retry -> {
        if (backoff.exhausted(attempts)) {
          outbox.markFailed(entry.id(), attempts, retry.error());
          logFailed(sink, entry, attempts, "out of attempts: " + retry.error());
          yield new DispatchSummary(0, 1, 0);
        }
        Duration delay = backoff.delayAfter(entry.attempts(), random.getAsDouble());
        if (retry.retryAfter() != null && retry.retryAfter().compareTo(delay) > 0) {
          delay = retry.retryAfter();
        }
        outbox.markForRetry(entry.id(), attempts, now.plus(delay), retry.error());
        log.warn(
            "Delivery to {} failed (attempt {} of {}), retrying after {}: event={} posting={}"
                + " error={}",
            sink.name(),
            attempts,
            backoff.maxAttempts(),
            delay,
            entry.event().eventId(),
            entry.event().key(),
            retry.error());
        yield new DispatchSummary(0, 0, 1);
      }
    };
  }

  private static void logFailed(Sink sink, OutboxEntry entry, int attempts, String reason) {
    log.error(
        "Outbox event permanently FAILED for sink {} after {} attempt(s): event={} type={}"
            + " posting={} reason={}",
        sink.name(),
        attempts,
        entry.event().eventId(),
        entry.event().type(),
        entry.event().key(),
        reason);
  }

  private record Batch(int claimed, DispatchSummary summary) {}
}
