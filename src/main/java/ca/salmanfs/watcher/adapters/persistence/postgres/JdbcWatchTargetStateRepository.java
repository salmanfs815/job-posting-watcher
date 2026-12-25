package ca.salmanfs.watcher.adapters.persistence.postgres;

import static ca.salmanfs.watcher.adapters.persistence.postgres.Sql.ts;

import ca.salmanfs.watcher.application.port.Validators;
import ca.salmanfs.watcher.application.port.WatchTargetStateRepository;
import java.sql.Types;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Per-board fetch health in PostgreSQL. */
public final class JdbcWatchTargetStateRepository implements WatchTargetStateRepository {

  private final JdbcClient jdbc;

  public JdbcWatchTargetStateRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Validators findValidators(String targetKey, Instant notBefore) {
    return jdbc.sql(
            """
            SELECT last_etag, last_modified FROM watch_target_state
            WHERE target_key = :targetKey AND last_full_fetch_at >= :notBefore
            """)
        .param("targetKey", targetKey)
        .param("notBefore", ts(notBefore), Types.TIMESTAMP_WITH_TIMEZONE)
        .query((row, n) -> new Validators(row.getString(1), row.getString(2)))
        .optional()
        .orElse(Validators.NONE);
  }

  @Override
  public void recordComplete(String targetKey, Instant at, Validators validators) {
    recordListing(targetKey, at, validators, at);
  }

  @Override
  public void recordIncomplete(String targetKey, Instant at) {
    recordListing(targetKey, at, Validators.NONE, null);
  }

  private void recordListing(
      String targetKey, Instant at, Validators validators, Instant fullFetchAt) {
    jdbc.sql(
            """
            INSERT INTO watch_target_state (
                target_key, last_success_at, consecutive_failures, last_etag, last_modified,
                last_full_fetch_at)
            VALUES (:targetKey, :at, 0, :etag, :lastModified, :fullFetchAt)
            ON CONFLICT (target_key) DO UPDATE SET
                last_success_at = EXCLUDED.last_success_at,
                consecutive_failures = 0,
                last_error = NULL,
                last_etag = EXCLUDED.last_etag,
                last_modified = EXCLUDED.last_modified,
                last_full_fetch_at = EXCLUDED.last_full_fetch_at
            """)
        .param("targetKey", targetKey)
        .param("at", ts(at), Types.TIMESTAMP_WITH_TIMEZONE)
        .param("etag", validators.etag(), Types.VARCHAR)
        .param("lastModified", validators.lastModified(), Types.VARCHAR)
        .param(
            "fullFetchAt",
            fullFetchAt == null ? null : ts(fullFetchAt),
            Types.TIMESTAMP_WITH_TIMEZONE)
        .update();
  }

  @Override
  public void recordNotModified(String targetKey, Instant at) {
    jdbc.sql(
            """
            UPDATE watch_target_state
            SET last_success_at = :at, consecutive_failures = 0, last_error = NULL
            WHERE target_key = :targetKey
            """)
        .param("targetKey", targetKey)
        .param("at", ts(at), Types.TIMESTAMP_WITH_TIMEZONE)
        .update();
  }

  @Override
  public void recordFailure(String targetKey, Instant at, String error) {
    jdbc.sql(
            """
            INSERT INTO watch_target_state (
                target_key, last_failure_at, last_error, consecutive_failures)
            VALUES (:targetKey, :at, :error, 1)
            ON CONFLICT (target_key) DO UPDATE SET
                last_failure_at = EXCLUDED.last_failure_at,
                last_error = EXCLUDED.last_error,
                consecutive_failures = watch_target_state.consecutive_failures + 1
            """)
        .param("targetKey", targetKey)
        .param("at", ts(at), Types.TIMESTAMP_WITH_TIMEZONE)
        .param("error", error, Types.VARCHAR)
        .update();
  }
}
