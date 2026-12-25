package ca.salmanfs.watcher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ca.salmanfs.watcher.adapters.persistence.postgres.PostgresTestDatabase;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The real application against a real database, dying before a run can record itself. */
@Testcontainers
class StartupFailureIT {

  @Container
  static final PostgreSQLContainer postgres = new PostgreSQLContainer(PostgresTestDatabase.IMAGE);

  private JdbcClient jdbc;

  @BeforeEach
  void emptyDatabase() {
    jdbc =
        JdbcClient.create(
            new org.springframework.jdbc.datasource.DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
    jdbc.sql("DROP SCHEMA public CASCADE").update();
    jdbc.sql("CREATE SCHEMA public").update();
  }

  private void migrateTo(String version) {
    Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .target(version)
        .load()
        .migrate();
  }

  private static void start(String... extra) {
    SpringApplication application = WatcherApplication.application();
    String[] common = {
      "--spring.datasource.url=" + postgres.getJdbcUrl(),
      "--spring.datasource.username=" + postgres.getUsername(),
      "--spring.datasource.password=" + postgres.getPassword(),
      "--logging.structured.format.console="
    };
    application.run(Stream.of(common, extra).flatMap(Stream::of).toArray(String[]::new));
  }

  private List<Map<String, Object>> rows() {
    return jdbc.sql("SELECT * FROM run").query().listOfRows();
  }

  @Test
  void invalidConfigurationLeavesAFailedRow() {
    migrateTo("latest");

    assertThatThrownBy(() -> start("--watcher.watchlist-path=does-not-exist.yml"))
        .isInstanceOf(RuntimeException.class);

    assertThat(rows())
        .singleElement()
        .satisfies(row -> {
          assertThat(row)
              .containsEntry("exit_status", "FAILED")
              .containsEntry("mode", "once")
              .containsEntry("error", "configuration: InvalidConfigurationException");
          assertThat(row.get("finished_at")).isNotNull();
        });
  }

  @Test
  void failedMigrationBeforeTheErrorColumnExistsStillLeavesARow() {
    migrateTo("2");
    // Someone changed an applied migration: Flyway refuses to go on, so V3 is never applied.
    jdbc.sql("UPDATE flyway_schema_history SET checksum = 1 WHERE version = '1'").update();

    assertThatThrownBy(() ->
            start(
                "--watcher.targets.source=assistant",
                "--watcher.assistant.base-url=http://localhost:1",
                "--watcher.assistant.hmac-secret=test"))
        .isInstanceOf(RuntimeException.class);

    assertThat(rows())
        .singleElement()
        .satisfies(row ->
            assertThat(row).containsEntry("exit_status", "FAILED").doesNotContainKey("error"));
  }

  @Test
  void unreachableDatabaseKeepsTheOriginalFailure() {
    assertThatThrownBy(() ->
            start(
                "--spring.datasource.url=jdbc:postgresql://localhost:1/watcher",
                "--watcher.watchlist-path=does-not-exist.yml"))
        .hasStackTraceContaining("does-not-exist.yml");
  }
}
