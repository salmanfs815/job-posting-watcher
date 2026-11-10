package ca.salmanfs.watcher.adapters.persistence.postgres;

import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * One PostgreSQL container shared by the repository tests, migrated with the real Flyway scripts.
 */
public final class PostgresTestDatabase {

  /** Same major version as docker-compose.yml and Neon's default. */
  public static final DockerImageName IMAGE = DockerImageName.parse("postgres:17-alpine");

  private static final PostgreSQLContainer<?> CONTAINER = new PostgreSQLContainer<>(IMAGE);
  private static DataSource dataSource;

  private PostgresTestDatabase() {}

  public static synchronized DataSource dataSource() {
    if (dataSource == null) {
      CONTAINER.start();
      dataSource =
          new DriverManagerDataSource(
              CONTAINER.getJdbcUrl(), CONTAINER.getUsername(), CONTAINER.getPassword());
      Flyway.configure().dataSource(dataSource).load().migrate();
    }
    return dataSource;
  }

  /** Empties every table between tests. */
  public static void truncate() {
    JdbcClient.create(dataSource())
        .sql("TRUNCATE posting, outbox, run, watch_target_state RESTART IDENTITY")
        .update();
  }
}
