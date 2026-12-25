package ca.salmanfs.watcher;

import ca.salmanfs.watcher.config.StartupFailureListener;
import ca.salmanfs.watcher.config.WatcherProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Entry point. In {@code once} mode the process performs one run and exits with the run's exit
 * code; in {@code scheduled} mode it stays up and runs on a cron schedule.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class WatcherApplication {

  public static void main(String[] args) {
    ConfigurableApplicationContext context = application().run(args);
    if (context.getBean(WatcherProperties.class).mode() == WatcherProperties.Mode.ONCE) {
      System.exit(SpringApplication.exit(context));
    }
  }

  /** The application with its start-up failure recording, shared with the tests. */
  static SpringApplication application() {
    SpringApplication application = new SpringApplication(WatcherApplication.class);
    application.addListeners(new StartupFailureListener());
    return application;
  }
}
