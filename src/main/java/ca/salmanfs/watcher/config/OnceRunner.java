package ca.salmanfs.watcher.config;

import ca.salmanfs.watcher.application.RunWatcher;
import ca.salmanfs.watcher.domain.Run;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

/**
 * {@code watcher.mode=once}: perform one run, then let the process exit with the run's exit code.
 * This is what an external scheduler (the cloud job, cron) invokes.
 */
@Component
@ConditionalOnExpression(
    "'${watcher.mode:once}'.equalsIgnoreCase('once') and ${watcher.runner-enabled:true}")
public class OnceRunner implements ApplicationRunner, ExitCodeGenerator {

  private final RunWatcher runWatcher;
  private volatile int exitCode;

  public OnceRunner(RunWatcher runWatcher) {
    this.runWatcher = runWatcher;
  }

  @Override
  public void run(ApplicationArguments args) {
    // An exception here means the run died before it could record an outcome. It is left to fail
    // the application, so StartupFailureListener records it and the process exits with 1.
    Run run = runWatcher.run("once");
    exitCode = run.status().exitCode();
  }

  @Override
  public int getExitCode() {
    return exitCode;
  }
}
