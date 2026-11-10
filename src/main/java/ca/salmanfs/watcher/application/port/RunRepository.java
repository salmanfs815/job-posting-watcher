package ca.salmanfs.watcher.application.port;

import ca.salmanfs.watcher.domain.Run;
import java.time.Instant;

/** Stores the record of each run. */
public interface RunRepository {

  void insert(Run run);

  void update(Run run);

  /** Deletes runs started before the cutoff; returns how many were removed. */
  int deleteStartedBefore(Instant cutoff);
}
