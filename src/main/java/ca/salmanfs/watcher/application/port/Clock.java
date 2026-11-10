package ca.salmanfs.watcher.application.port;

import java.time.Instant;

/** Source of the current time, so use cases can be tested with a controllable clock. */
public interface Clock {
  Instant now();
}
