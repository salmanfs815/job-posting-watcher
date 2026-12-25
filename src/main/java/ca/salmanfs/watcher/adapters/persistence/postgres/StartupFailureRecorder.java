package ca.salmanfs.watcher.adapters.persistence.postgres;

import static ca.salmanfs.watcher.adapters.persistence.postgres.Sql.ts;

import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.Properties;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Writes a {@code FAILED} run row for a process that died before it could record its own.
 *
 * <p>Uses its own short-lived connection, because the application's pool may never have been
 * created or may already be closed.
 */
public final class StartupFailureRecorder {

  private static final String UNDEFINED_COLUMN = "42703";

  private final JdbcClient jdbc;

  public StartupFailureRecorder(String url, String username, String password) {
    Properties connection = new Properties();
    if (username != null) {
      connection.setProperty("user", username);
    }
    if (password != null) {
      connection.setProperty("password", password);
    }
    // Seconds. Long enough for a scaled-to-zero Neon compute to wake, short enough not to hang.
    connection.setProperty("connectTimeout", "15");
    connection.setProperty("socketTimeout", "15");
    this.jdbc = JdbcClient.create(new DriverManagerDataSource(url, connection));
  }

  /**
   * @throws DataAccessException if the row could not be written (database unreachable, or no schema
   *     yet)
   */
  public void record(Instant at, String mode, String error) {
    try {
      insert(at, mode, error);
    } catch (DataAccessException e) {
      if (!(e.getMostSpecificCause() instanceof SQLException sql)
          || !UNDEFINED_COLUMN.equals(sql.getSQLState())) {
        throw e;
      }
      // The migration that adds the column is what failed: a row without a reason beats no row.
      insertWithoutError(at, mode);
    }
  }

  private void insert(Instant at, String mode, String error) {
    jdbc.sql(
            "INSERT INTO run (id, started_at, finished_at, mode, exit_status, error)"
                + " VALUES (:id, :at, :at, :mode, 'FAILED', :error)")
        .param("id", UUID.randomUUID())
        .param("at", ts(at), Types.TIMESTAMP_WITH_TIMEZONE)
        .param("mode", mode)
        .param("error", error)
        .update();
  }

  private void insertWithoutError(Instant at, String mode) {
    jdbc.sql(
            "INSERT INTO run (id, started_at, finished_at, mode, exit_status)"
                + " VALUES (:id, :at, :at, :mode, 'FAILED')")
        .param("id", UUID.randomUUID())
        .param("at", ts(at), Types.TIMESTAMP_WITH_TIMEZONE)
        .param("mode", mode)
        .update();
  }
}
