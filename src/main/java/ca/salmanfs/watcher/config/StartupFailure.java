package ca.salmanfs.watcher.config;

import java.sql.SQLException;
import org.springframework.boot.context.properties.ConfigurationPropertiesBindException;

/**
 * Describes a start-up failure in one short line that is safe to store: a category, the exception
 * type and the SQLSTATE if there is one. Exception messages are left out on purpose, because they
 * can contain hosts, user names or configuration values. The full error is in the process log.
 */
final class StartupFailure {

  private StartupFailure() {}

  static String describe(Throwable failure) {
    String category = "startup";
    Throwable culprit = failure;
    String sqlState = null;
    int depth = 0;
    for (Throwable t = failure; t != null && depth < 50; t = t.getCause(), depth++) {
      if (category.equals("startup")) {
        culprit = t; // the deepest cause, unless a more telling one is found
        category = categoryOf(t);
      }
      if (t instanceof SQLException sql && sql.getSQLState() != null) {
        sqlState = sql.getSQLState();
      }
    }
    return category
        + ": "
        + culprit.getClass().getSimpleName()
        + (sqlState == null ? "" : " (SQLSTATE " + sqlState + ")");
  }

  private static String categoryOf(Throwable t) {
    if (t instanceof InvalidConfigurationException
        || t instanceof ConfigurationPropertiesBindException) {
      return "configuration";
    }
    if (t.getClass().getName().startsWith("org.flywaydb.")) {
      return "migration";
    }
    return t instanceof SQLException ? "database" : "startup";
  }
}
