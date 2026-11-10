package ca.salmanfs.watcher.config;

/**
 * The configuration is invalid in a way property validation alone cannot express. Reported at
 * start-up as a short description and an action instead of a stack trace.
 */
public class InvalidConfigurationException extends RuntimeException {

  private final String action;

  public InvalidConfigurationException(String description, String action) {
    super(description);
    this.action = action;
  }

  public InvalidConfigurationException(String description, String action, Throwable cause) {
    super(description, cause);
    this.action = action;
  }

  public String action() {
    return action;
  }
}
