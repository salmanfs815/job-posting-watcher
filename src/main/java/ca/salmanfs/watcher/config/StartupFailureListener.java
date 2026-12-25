package ca.salmanfs.watcher.config;

import ca.salmanfs.watcher.adapters.persistence.postgres.StartupFailureRecorder;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationFailedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.Environment;

/**
 * Leaves a {@code FAILED} run row when the process dies before a run can record itself (invalid
 * configuration, failed migration, run lock not available), so the run table shows the failure even
 * where console logs are not kept.
 *
 * <p>Registered on the {@code SpringApplication} rather than as a bean, because the context may
 * never have been created. Best effort: if the database is unreachable, only the exit code and the
 * log tell. It never replaces the original failure.
 */
public final class StartupFailureListener implements ApplicationListener<ApplicationFailedEvent> {

  private static final Logger log = LoggerFactory.getLogger(StartupFailureListener.class);

  @Override
  public void onApplicationEvent(ApplicationFailedEvent event) {
    if (event.getApplicationContext() == null) {
      return; // the environment itself could not be loaded, so there is no database to write to
    }
    String error = StartupFailure.describe(event.getException());
    try {
      Environment env = event.getApplicationContext().getEnvironment();
      String url = env.getProperty("spring.datasource.url");
      if (url == null || url.isBlank()) {
        return;
      }
      new StartupFailureRecorder(
              url,
              env.getProperty("spring.datasource.username"),
              env.getProperty("spring.datasource.password"))
          .record(Instant.now(), mode(env), error);
      log.info("Recorded the start-up failure in the run table: {}", error);
    } catch (RuntimeException e) {
      log.warn(
          "Could not record the start-up failure ({}) in the run table: {}",
          error,
          StartupFailure.describe(e));
    }
  }

  /** The configured mode may itself be the invalid value, so only known ones are stored. */
  private static String mode(Environment env) {
    String mode = env.getProperty("watcher.mode", "");
    for (WatcherProperties.Mode known : WatcherProperties.Mode.values()) {
      if (known.name().equalsIgnoreCase(mode.strip())) {
        return known.name().toLowerCase(java.util.Locale.ROOT);
      }
    }
    return "unknown";
  }
}
