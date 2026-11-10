package ca.salmanfs.watcher.adapters.persistence.postgres;

import static ca.salmanfs.watcher.adapters.persistence.postgres.Sql.ts;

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
  public void recordSuccess(String targetKey, Instant at, String etag, String lastModified) {
    jdbc.sql(
            """
            INSERT INTO watch_target_state (
                target_key, last_success_at, consecutive_failures, last_etag, last_modified)
            VALUES (:targetKey, :at, 0, :etag, :lastModified)
            ON CONFLICT (target_key) DO UPDATE SET
                last_success_at = EXCLUDED.last_success_at,
                consecutive_failures = 0,
                last_error = NULL,
                last_etag = EXCLUDED.last_etag,
                last_modified = EXCLUDED.last_modified
            """)
        .param("targetKey", targetKey)
        .param("at", ts(at), Types.TIMESTAMP_WITH_TIMEZONE)
        .param("etag", etag, Types.VARCHAR)
        .param("lastModified", lastModified, Types.VARCHAR)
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
