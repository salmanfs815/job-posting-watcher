package ca.salmanfs.watcher.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;

class StartupFailureTest {

  private static final String SECRET = "password=hunter2 host=db.example.test";

  @Test
  void namesTheCategoryAndTypeButNeverTheMessage() {
    assertThat(
            StartupFailure.describe(
                new IllegalStateException(
                    SECRET, new InvalidConfigurationException(SECRET, SECRET))))
        .isEqualTo("configuration: InvalidConfigurationException");
    assertThat(
            StartupFailure.describe(new FlywayException(SECRET, new SQLException(SECRET, "42601"))))
        .isEqualTo("migration: FlywayException (SQLSTATE 42601)");
    assertThat(
            StartupFailure.describe(
                new IllegalStateException(SECRET, new SQLException(SECRET, "08001"))))
        .isEqualTo("database: SQLException (SQLSTATE 08001)");
    assertThat(
            StartupFailure.describe(
                new IllegalStateException(SECRET, new NullPointerException(SECRET))))
        .isEqualTo("startup: NullPointerException");
  }
}
