package ca.salmanfs.watcher.adapters.persistence.postgres;

import ca.salmanfs.watcher.application.port.RunLock;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Prevents overlapping runs with a session-level PostgreSQL advisory lock.
 *
 * <p>The lock belongs to a database session, so one dedicated connection is held for the whole run.
 * If the process dies, the session ends and PostgreSQL releases the lock by itself: there is no
 * stale lock to clean up. This needs a direct connection; a transaction-pooling proxy (such as
 * Neon's pooled endpoint) does not keep a session per client.
 */
public final class PostgresRunLock implements RunLock {

  private static final Logger log = LoggerFactory.getLogger(PostgresRunLock.class);

  private final DataSource dataSource;
  private final long lockKey;

  public PostgresRunLock(DataSource dataSource, long lockKey) {
    this.dataSource = dataSource;
    this.lockKey = lockKey;
  }

  @Override
  public Optional<Held> tryAcquire() {
    Connection connection = null;
    try {
      connection = dataSource.getConnection();
      connection.setAutoCommit(true);
      try (PreparedStatement statement =
          connection.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
        statement.setLong(1, lockKey);
        try (ResultSet result = statement.executeQuery()) {
          if (result.next() && result.getBoolean(1)) {
            return Optional.of(new HeldLock(connection, lockKey));
          }
        }
      }
      connection.close();
      return Optional.empty();
    } catch (SQLException e) {
      closeQuietly(connection);
      throw new IllegalStateException("Could not try the run lock: " + e.getMessage(), e);
    }
  }

  private static void closeQuietly(Connection connection) {
    if (connection != null) {
      try {
        connection.close();
      } catch (SQLException e) {
        log.debug("Closing the lock connection failed", e);
      }
    }
  }

  private record HeldLock(Connection connection, long lockKey) implements Held {

    @Override
    public void close() {
      try (PreparedStatement statement =
          connection.prepareStatement("SELECT pg_advisory_unlock(?)")) {
        statement.setLong(1, lockKey);
        statement.execute();
      } catch (SQLException e) {
        // Closing the session below releases the lock anyway.
        log.warn("Explicit unlock failed; relying on session close: {}", e.getMessage());
      } finally {
        closeQuietly(connection);
      }
    }
  }
}
