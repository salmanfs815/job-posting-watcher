package ca.salmanfs.watcher.application;

import ca.salmanfs.watcher.application.port.Clock;
import ca.salmanfs.watcher.application.port.Metrics;
import ca.salmanfs.watcher.application.port.OutboxRepository;
import ca.salmanfs.watcher.application.port.RunLock;
import ca.salmanfs.watcher.application.port.RunRepository;
import ca.salmanfs.watcher.application.port.Tracer;
import ca.salmanfs.watcher.application.port.WatchTargetSource;
import ca.salmanfs.watcher.domain.CompanyBoard;
import ca.salmanfs.watcher.domain.Run;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * Orchestrates one run: take the lock, ingest every target in isolation, dispatch the outbox, prune
 * old data, and record what happened.
 *
 * <p>Dispatch always runs, even when no target could be loaded or ingested, so events left pending
 * by an earlier run are still delivered.
 */
public final class RunWatcher {

  private static final Logger log = LoggerFactory.getLogger(RunWatcher.class);
  private static final String RUN_ID = "run_id";

  private final RunLock runLock;
  private final WatchTargetSource targetSource;
  private final IngestTarget ingestTarget;
  private final DispatchOutbox dispatchOutbox;
  private final PruneData pruneData;
  private final RunRepository runs;
  private final OutboxRepository outbox;
  private final Clock clock;
  private final Tracer tracer;
  private final Metrics metrics;

  public RunWatcher(
      RunLock runLock,
      WatchTargetSource targetSource,
      IngestTarget ingestTarget,
      DispatchOutbox dispatchOutbox,
      PruneData pruneData,
      RunRepository runs,
      OutboxRepository outbox,
      Clock clock,
      Tracer tracer,
      Metrics metrics) {
    this.runLock = runLock;
    this.targetSource = targetSource;
    this.ingestTarget = ingestTarget;
    this.dispatchOutbox = dispatchOutbox;
    this.pruneData = pruneData;
    this.runs = runs;
    this.outbox = outbox;
    this.clock = clock;
    this.tracer = tracer;
    this.metrics = metrics;
  }

  public RunWatcher(
      RunLock runLock,
      WatchTargetSource targetSource,
      IngestTarget ingestTarget,
      DispatchOutbox dispatchOutbox,
      PruneData pruneData,
      RunRepository runs,
      OutboxRepository outbox,
      Clock clock) {
    this(
        runLock,
        targetSource,
        ingestTarget,
        dispatchOutbox,
        pruneData,
        runs,
        outbox,
        clock,
        Tracer.NOOP,
        Metrics.NOOP);
  }

  /**
   * Executes one run.
   *
   * @param mode how the run was triggered ({@code once} or {@code scheduled}), recorded on the run
   */
  public Run run(String mode) {
    UUID runId = UUID.randomUUID();
    MDC.put(RUN_ID, runId.toString());
    try {
      Optional<RunLock.Held> lock = runLock.tryAcquire();
      if (lock.isEmpty()) {
        log.info("Another watcher run is in progress; exiting without doing anything");
        return Run.skipped(runId, clock.now(), mode);
      }
      try (RunLock.Held held = lock.get();
          Tracer.Span span =
              tracer.start(
                  "watcher.run",
                  Map.of("run.id", runId.toString(), "run.mode", mode),
                  java.util.List.of())) {
        if (span.traceId() != null) {
          MDC.put("trace_id", span.traceId());
          MDC.put("span_id", span.spanId());
        }
        try {
          Run run = execute(runId, mode);
          span.attribute("run.status", run.status().name());
          span.attribute("targets.attempted", run.targetsAttempted());
          span.attribute("targets.failed", run.targetsFailed());
          span.attribute("postings.created", run.postingsCreated());
          span.attribute("postings.updated", run.postingsUpdated());
          span.attribute("postings.closed", run.postingsClosed());
          span.attribute("outbox.delivered", run.outboxDelivered());
          span.attribute("outbox.failed", run.outboxFailed());
          return run;
        } finally {
          MDC.remove("trace_id");
          MDC.remove("span_id");
        }
      }
    } finally {
      MDC.remove(RUN_ID);
    }
  }

  private Run execute(UUID runId, String mode) {
    Run run = Run.started(runId, clock.now(), mode);
    runs.insert(run);
    boolean fatal = false;
    int retrying = 0;

    List<CompanyBoard> targets = List.of();
    try {
      targets = distinctTargets(targetSource.load());
      if (targets.isEmpty()) {
        log.warn("The watch-target source returned no boards; nothing to ingest");
      }
    } catch (RuntimeException e) {
      fatal = true;
      log.error("Could not load watch targets; skipping ingestion for this run", e);
    }

    for (CompanyBoard board : targets) {
      TargetResult result;
      try {
        result = ingestTarget.ingest(board);
      } catch (RuntimeException e) {
        log.error("Unexpected error ingesting {}", board.targetKey(), e);
        result = TargetResult.failed(board, IngestTarget.describe(e));
      }
      run =
          result.success()
              ? run.withTargetSucceeded(result.created(), result.updated(), result.closed())
              : run.withTargetFailed();
    }

    try {
      DispatchSummary dispatched = dispatchOutbox.dispatch();
      run = run.withDispatch(dispatched.delivered(), dispatched.failed());
      retrying = dispatched.retrying();
    } catch (RuntimeException e) {
      fatal = true;
      log.error("Outbox dispatch failed; pending events stay queued for the next run", e);
    }

    try {
      pruneData.prune();
    } catch (RuntimeException e) {
      log.warn("Pruning failed; it will be retried on the next run", e);
    }

    run = run.finished(clock.now(), fatal);
    try {
      runs.update(run);
    } catch (RuntimeException e) {
      log.error("Could not record the outcome of run {}", run.id(), e);
    }
    logSummary(run, retrying);
    metrics.runFinished(
        run.status().name().toLowerCase(java.util.Locale.ROOT),
        java.time.Duration.between(run.startedAt(), run.finishedAt()));
    return run;
  }

  private void logSummary(Run run, int retrying) {
    int pending = -1;
    try {
      pending = outbox.countPending();
    } catch (RuntimeException e) {
      log.debug("Could not count pending outbox rows", e);
    }
    log.info(
        "Run summary: status={} mode={} durationMs={} targets={}/{} ok ({} failed) postings"
            + " created={} updated={} closed={} outbox delivered={} failed={} retrying={}"
            + " pending={}",
        run.status(),
        run.mode(),
        java.time.Duration.between(run.startedAt(), run.finishedAt()).toMillis(),
        run.targetsSucceeded(),
        run.targetsAttempted(),
        run.targetsFailed(),
        run.postingsCreated(),
        run.postingsUpdated(),
        run.postingsClosed(),
        run.outboxDelivered(),
        run.outboxFailed(),
        retrying,
        pending);
  }

  private static List<CompanyBoard> distinctTargets(List<CompanyBoard> boards) {
    Map<String, CompanyBoard> byKey = new LinkedHashMap<>();
    for (CompanyBoard board : boards) {
      byKey.putIfAbsent(board.targetKey(), board);
    }
    return List.copyOf(byKey.values());
  }
}
