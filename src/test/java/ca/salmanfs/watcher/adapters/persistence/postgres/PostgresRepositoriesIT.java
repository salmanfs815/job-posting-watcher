package ca.salmanfs.watcher.adapters.persistence.postgres;

import static ca.salmanfs.watcher.domain.TestPostings.posting;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ca.salmanfs.watcher.application.port.OutboxEntry;
import ca.salmanfs.watcher.application.port.OutboxEvent;
import ca.salmanfs.watcher.application.port.RunLock;
import ca.salmanfs.watcher.application.port.Validators;
import ca.salmanfs.watcher.domain.Compensation;
import ca.salmanfs.watcher.domain.KnownPosting;
import ca.salmanfs.watcher.domain.Posting;
import ca.salmanfs.watcher.domain.PostingChange;
import ca.salmanfs.watcher.domain.PostingKey;
import ca.salmanfs.watcher.domain.Run;
import ca.salmanfs.watcher.domain.RunStatus;
import ca.salmanfs.watcher.domain.TestPostings;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import tools.jackson.databind.json.JsonMapper;

class PostgresRepositoriesIT {

  private static final Instant NOW = Instant.parse("2026-11-09T12:00:00Z");

  private final DataSource dataSource = PostgresTestDatabase.dataSource();
  private final JdbcClient jdbc = JdbcClient.create(dataSource);
  private final JsonMapper json = JsonMapper.builder().build();
  private final JdbcPostingRepository postings = new JdbcPostingRepository(jdbc, json);
  private final JdbcOutboxRepository outbox = new JdbcOutboxRepository(jdbc, json);
  private final JdbcRunRepository runs = new JdbcRunRepository(jdbc);
  private final JdbcWatchTargetStateRepository states = new JdbcWatchTargetStateRepository(jdbc);
  private final SpringUnitOfWork unitOfWork =
      new SpringUnitOfWork(new DataSourceTransactionManager(dataSource));

  @BeforeEach
  void clean() {
    PostgresTestDatabase.truncate();
  }

  private static OutboxEvent created(Posting posting, String sink, Instant at) {
    return OutboxEvent.of(UUID.randomUUID(), sink, new PostingChange.Created(posting), at);
  }

  private int count(String table) {
    return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
  }

  @Test
  void postingUpsertAndOutboxRowCommitTogether() {
    unitOfWork.inTransaction(() -> {
      postings.upsert(posting("1"), NOW);
      outbox.add(created(posting("1"), "email", NOW), "00-abc-def-01");
      return null;
    });

    assertThat(count("posting")).isEqualTo(1);
    assertThat(count("outbox")).isEqualTo(1);
  }

  @Test
  void rollbackLeavesNeitherPostingNorOutboxRow() {
    assertThatThrownBy(() ->
            unitOfWork.inTransaction(() -> {
              postings.upsert(posting("1"), NOW);
              outbox.add(created(posting("1"), "email", NOW), null);
              throw new IllegalStateException("crash after both writes");
            }))
        .hasMessage("crash after both writes");

    assertThat(count("posting")).isZero();
    assertThat(count("outbox")).isZero();
  }

  @Test
  void upsertTracksStateForChangeDetection() {
    Posting original = posting("1");
    postings.upsert(original, NOW);
    postings.upsert(posting("2"), NOW);
    postings.markClosed(posting("2").key(), NOW);

    Map<PostingKey, KnownPosting> known = postings.findKnownByTarget("greenhouse:acme");
    assertThat(known).hasSize(2);
    assertThat(known.get(original.key()).contentHash()).isEqualTo(original.contentHash());
    assertThat(known.get(original.key()).closed()).isFalse();
    assertThat(known.get(posting("2").key()).closed()).isTrue();
    assertThat(postings.findKnownByTarget("lever:acme")).isEmpty();

    // Re-upserting a closed posting reopens it and keeps first_seen_at.
    Instant later = NOW.plus(1, ChronoUnit.DAYS);
    postings.upsert(posting("2"), later);
    assertThat(postings.findKnownByTarget("greenhouse:acme").get(posting("2").key()).closed())
        .isFalse();
    assertThat(
            jdbc.sql("SELECT first_seen_at < last_seen_at FROM posting WHERE key = :key")
                .param("key", posting("2").key().value())
                .query(Boolean.class)
                .single())
        .isTrue();

    postings.markSeen("greenhouse:acme", List.of(original.key()), later);
    assertThat(
            jdbc.sql("SELECT count(*) FROM posting WHERE last_seen_at = :at")
                .param("at", Sql.ts(later))
                .query(Integer.class)
                .single())
        .isEqualTo(2);
  }

  @Test
  void outboxPayloadMatchesTheContractShapeAndRoundTrips() {
    Posting posting =
        TestPostings.posting("1", "Senior Backend Engineer")
            .employmentType("FullTime")
            .compensation(
                new Compensation(new BigDecimal("140000"), new BigDecimal("170000"), "CAD", "year"))
            .updatedAt(NOW)
            .build();
    OutboxEvent event = created(posting, "assistant", NOW);
    outbox.add(event, "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
    outbox.add(
        OutboxEvent.of(
            UUID.randomUUID(), "assistant", new PostingChange.Closed(posting("9").key()), NOW),
        null);

    String payload =
        jdbc.sql("SELECT payload::text FROM outbox WHERE id = 1").query(String.class).single();
    assertThat(payload)
        .contains("\"eventId\": \"" + event.eventId())
        .contains("\"type\": \"posting.created\"")
        .contains("\"target\": {\"token\": \"acme\", \"platform\": \"greenhouse\"}")
        .contains("\"key\": \"greenhouse:acme:1\"")
        .contains("\"compensation\": {\"max\": 170000, \"min\": 140000");

    List<OutboxEntry> claimed =
        unitOfWork.inTransaction(() -> outbox.claimDue("assistant", NOW, 10));
    assertThat(claimed).hasSize(2);
    assertThat(claimed.get(0).event()).isEqualTo(event);
    assertThat(claimed.get(0).traceContext()).startsWith("00-4bf92f35");
    assertThat(claimed.get(1).event().posting()).isNull();
    assertThat(claimed.get(1).event().type()).isEqualTo("posting.closed");
  }

  @Test
  void claimDueHonoursSinkStatusAndSchedule() {
    outbox.add(created(posting("1"), "email", NOW), null);
    outbox.add(created(posting("2"), "email", NOW), null);
    outbox.add(created(posting("3"), "assistant", NOW), null);
    outbox.markForRetry(2, 1, NOW.plusSeconds(60), "HTTP 503");

    assertThat(unitOfWork.inTransaction(() -> outbox.claimDue("email", NOW, 10)))
        .extracting(OutboxEntry::id)
        .containsExactly(1L);
    assertThat(unitOfWork.inTransaction(() -> outbox.claimDue("email", NOW.plusSeconds(61), 10)))
        .extracting(OutboxEntry::id, OutboxEntry::attempts)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(1L, 0), org.assertj.core.groups.Tuple.tuple(2L, 1));

    outbox.markDelivered(1, 1, NOW);
    outbox.markFailed(2, 8, "out of attempts");
    assertThat(unitOfWork.inTransaction(() -> outbox.claimDue("email", NOW.plusSeconds(61), 10)))
        .isEmpty();
    assertThat(outbox.countPending()).isEqualTo(1);
    assertThat(
            jdbc.sql("SELECT status || ':' || last_error FROM outbox WHERE id = 2")
                .query(String.class)
                .single())
        .isEqualTo("FAILED:out of attempts");
  }

  @Test
  void concurrentDispatchersSkipLockedRows() throws Exception {
    for (int i = 1; i <= 3; i++) {
      outbox.add(created(posting(String.valueOf(i)), "email", NOW), null);
    }
    CountDownLatch claimed = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);

    CompletableFuture<List<Long>> first =
        CompletableFuture.supplyAsync(() ->
            unitOfWork.inTransaction(() -> {
              List<Long> ids =
                  outbox.claimDue("email", NOW, 2).stream().map(OutboxEntry::id).toList();
              claimed.countDown();
              await(release);
              return ids;
            }));
    assertThat(claimed.await(10, TimeUnit.SECONDS)).isTrue();

    List<Long> second =
        unitOfWork.inTransaction(
            () -> outbox.claimDue("email", NOW, 10).stream().map(OutboxEntry::id).toList());
    release.countDown();

    assertThat(first.get(10, TimeUnit.SECONDS)).containsExactly(1L, 2L);
    assertThat(second).as("rows locked by the first dispatcher are skipped").containsExactly(3L);
  }

  @Test
  void advisoryLockPreventsOverlappingRuns() {
    PostgresRunLock lock = new PostgresRunLock(dataSource, 42L);
    PostgresRunLock otherProcess = new PostgresRunLock(dataSource, 42L);

    Optional<RunLock.Held> held = lock.tryAcquire();
    assertThat(held).isPresent();
    assertThat(otherProcess.tryAcquire()).as("second run while the first holds the lock").isEmpty();

    held.get().close();
    Optional<RunLock.Held> again = otherProcess.tryAcquire();
    assertThat(again).as("lock is free after the first run ends").isPresent();
    again.get().close();
  }

  @Test
  void retentionDeletesOnlyExpiredRows() {
    Instant old = NOW.minus(100, ChronoUnit.DAYS);
    postings.upsert(posting("old"), old);
    postings.markClosed(posting("old").key(), old);
    postings.upsert(posting("recentlyClosed"), NOW);
    postings.markClosed(posting("recentlyClosed").key(), NOW);
    postings.upsert(posting("open"), old);

    outbox.add(created(posting("old"), "email", old), null);
    outbox.markDelivered(1, 1, old);
    outbox.add(created(posting("open"), "email", old), null); // pending: never pruned
    outbox.add(created(posting("open"), "assistant", old), null);
    outbox.markFailed(3, 8, "rejected"); // failed: kept for inspection

    runs.insert(Run.started(UUID.randomUUID(), old, "once"));
    runs.insert(Run.started(UUID.randomUUID(), NOW, "once"));

    Instant cutoff90 = NOW.minus(90, ChronoUnit.DAYS);
    assertThat(postings.deleteClosedBefore(cutoff90)).isEqualTo(1);
    assertThat(outbox.deleteDeliveredBefore(NOW.minus(14, ChronoUnit.DAYS))).isEqualTo(1);
    assertThat(runs.deleteStartedBefore(cutoff90)).isEqualTo(1);

    assertThat(count("posting")).isEqualTo(2);
    assertThat(count("outbox")).isEqualTo(2);
    assertThat(count("run")).isEqualTo(1);
  }

  @Test
  void runRecordIsUpdatedWithTheOutcome() {
    Run run = Run.started(UUID.randomUUID(), NOW, "scheduled");
    runs.insert(run);
    runs.update(
        run.withTargetSucceeded(3, 1, 2).withDispatch(3, 0).finished(NOW.plusSeconds(4), false));

    Map<String, Object> row =
        jdbc.sql("SELECT * FROM run WHERE id = :id").param("id", run.id()).query().singleRow();
    assertThat(row)
        .containsEntry("mode", "scheduled")
        .containsEntry("postings_created", 3)
        .containsEntry("postings_closed", 2)
        .containsEntry("outbox_delivered", 3)
        .containsEntry("exit_status", RunStatus.SUCCEEDED.name());
    assertThat(row.get("finished_at")).isNotNull();
  }

  @Test
  void targetStateCountsConsecutiveFailures() {
    states.recordFailure("lever:acme", NOW, "HTTP 500");
    states.recordFailure("lever:acme", NOW, "HTTP 502");
    assertThat(
            jdbc.sql("SELECT consecutive_failures || ':' || last_error FROM watch_target_state")
                .query(String.class)
                .single())
        .isEqualTo("2:HTTP 502");

    Validators etag = new Validators("W/\"abc\"", null);
    states.recordComplete("lever:acme", NOW, etag);
    Map<String, Object> row = jdbc.sql("SELECT * FROM watch_target_state").query().singleRow();
    assertThat(row)
        .containsEntry("consecutive_failures", 0)
        .containsEntry("last_error", null)
        .containsEntry("last_etag", "W/\"abc\"");
  }

  @Test
  void validatorsAreServedOnlyFromARecentCompleteListing() {
    Validators etag = new Validators("W/\"abc\"", null);
    assertThat(states.findValidators("lever:acme", NOW)).isEqualTo(Validators.NONE);

    states.recordComplete("lever:acme", NOW, etag);
    states.recordFailure("lever:acme", NOW, "HTTP 500");
    states.recordNotModified("lever:acme", NOW.plusSeconds(60));
    assertThat(states.findValidators("lever:acme", NOW)).isEqualTo(etag);
    assertThat(states.findValidators("lever:acme", NOW.plusSeconds(1)))
        .as("not modified does not make the listing any newer")
        .isEqualTo(Validators.NONE);

    states.recordIncomplete("lever:acme", NOW);
    assertThat(states.findValidators("lever:acme", NOW)).isEqualTo(Validators.NONE);
  }

  @Test
  void validatorsSavedBeforeTheUpgradeAreNotTrusted() {
    jdbc.sql("INSERT INTO watch_target_state (target_key, last_etag) VALUES ('lever:old', 'x')")
        .update();

    assertThat(states.findValidators("lever:old", Instant.EPOCH)).isEqualTo(Validators.NONE);
  }

  @Test
  void markOpenSeenLeavesClosedAndOtherBoardsAlone() {
    postings.upsert(posting("open"), NOW);
    postings.upsert(posting("closed"), NOW);
    postings.markClosed(posting("closed").key(), NOW);

    postings.markOpenSeen("greenhouse:other", NOW.plusSeconds(9));
    postings.markOpenSeen("greenhouse:acme", NOW.plusSeconds(5));

    assertThat(
            jdbc.sql("SELECT external_id FROM posting WHERE last_seen_at = :at")
                .param("at", Sql.ts(NOW.plusSeconds(5)))
                .query(String.class)
                .list())
        .containsExactly("open");
  }

  private static void await(CountDownLatch latch) {
    try {
      latch.await(10, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
