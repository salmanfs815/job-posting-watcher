package ca.salmanfs.watcher.adapters.persistence.postgres;

import static ca.salmanfs.watcher.adapters.persistence.postgres.Sql.ts;

import ca.salmanfs.watcher.application.port.RunRepository;
import ca.salmanfs.watcher.domain.Run;
import java.sql.Types;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Run records in PostgreSQL. */
public final class JdbcRunRepository implements RunRepository {

  private final JdbcClient jdbc;

  public JdbcRunRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(Run run) {
    jdbc.sql(
            "INSERT INTO run (id, started_at, mode, exit_status)"
                + " VALUES (:id, :startedAt, :mode, :status)")
        .param("id", run.id())
        .param("startedAt", ts(run.startedAt()), Types.TIMESTAMP_WITH_TIMEZONE)
        .param("mode", run.mode())
        .param("status", run.status().name())
        .update();
  }

  @Override
  public void update(Run run) {
    jdbc.sql(
            """
            UPDATE run SET
                finished_at = :finishedAt,
                targets_attempted = :targetsAttempted,
                targets_succeeded = :targetsSucceeded,
                targets_failed = :targetsFailed,
                postings_created = :postingsCreated,
                postings_updated = :postingsUpdated,
                postings_closed = :postingsClosed,
                outbox_delivered = :outboxDelivered,
                outbox_failed = :outboxFailed,
                exit_status = :status
            WHERE id = :id
            """)
        .param("finishedAt", ts(run.finishedAt()), Types.TIMESTAMP_WITH_TIMEZONE)
        .param("targetsAttempted", run.targetsAttempted())
        .param("targetsSucceeded", run.targetsSucceeded())
        .param("targetsFailed", run.targetsFailed())
        .param("postingsCreated", run.postingsCreated())
        .param("postingsUpdated", run.postingsUpdated())
        .param("postingsClosed", run.postingsClosed())
        .param("outboxDelivered", run.outboxDelivered())
        .param("outboxFailed", run.outboxFailed())
        .param("status", run.status().name())
        .param("id", run.id())
        .update();
  }

  @Override
  public int deleteStartedBefore(Instant cutoff) {
    return jdbc.sql("DELETE FROM run WHERE started_at < :cutoff")
        .param("cutoff", ts(cutoff), Types.TIMESTAMP_WITH_TIMEZONE)
        .update();
  }
}
