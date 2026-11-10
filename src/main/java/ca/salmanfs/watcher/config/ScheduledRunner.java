package ca.salmanfs.watcher.config;

import ca.salmanfs.watcher.application.RunWatcher;
import java.time.ZoneId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.stereotype.Component;

/**
 * {@code watcher.mode=scheduled}: stay up and run on a cron schedule, for self-hosting without an
 * external scheduler. A single scheduler thread means runs never overlap inside the process; the
 * database lock covers other processes.
 */
@Component
@ConditionalOnExpression(
    "'${watcher.mode:once}'.equalsIgnoreCase('scheduled') and ${watcher.runner-enabled:true}")
public class ScheduledRunner implements ApplicationRunner, DisposableBean {

  private static final Logger log = LoggerFactory.getLogger(ScheduledRunner.class);

  private final RunWatcher runWatcher;
  private final WatcherProperties.Schedule schedule;
  private final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();

  public ScheduledRunner(RunWatcher runWatcher, WatcherProperties properties) {
    this.runWatcher = runWatcher;
    this.schedule = properties.schedule();
  }

  @Override
  public void run(ApplicationArguments args) {
    CronTrigger trigger;
    try {
      trigger = new CronTrigger(schedule.cron(), ZoneId.of(schedule.zone()));
    } catch (RuntimeException e) {
      throw new InvalidConfigurationException(
          "watcher.schedule is invalid: " + e.getMessage(),
          "Use a six-field Spring cron expression such as '0 0 */3 * * *' and a valid time zone.",
          e);
    }
    scheduler.setPoolSize(1);
    scheduler.setThreadNamePrefix("watcher-");
    // Non-daemon thread: keeps this non-web application alive between runs.
    scheduler.setDaemon(false);
    scheduler.initialize();
    scheduler.schedule(this::runSafely, trigger);
    log.info("Scheduled mode: cron '{}' in zone {}", schedule.cron(), schedule.zone());
    if (schedule.runOnStartup()) {
      scheduler.execute(this::runSafely);
    }
  }

  private void runSafely() {
    try {
      runWatcher.run("scheduled");
    } catch (RuntimeException e) {
      log.error("Scheduled run failed; the next one will still be attempted", e);
    }
  }

  @Override
  public void destroy() {
    scheduler.shutdown();
  }
}
