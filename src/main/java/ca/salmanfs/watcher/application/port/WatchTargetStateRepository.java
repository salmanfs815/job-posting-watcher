package ca.salmanfs.watcher.application.port;

import java.time.Instant;

/** Tracks the health of each watched board across runs. */
public interface WatchTargetStateRepository {

  /** Records a successful fetch and resets the consecutive-failure count. */
  void recordSuccess(String targetKey, Instant at, String etag, String lastModified);

  /** Records a failed fetch and increments the consecutive-failure count. */
  void recordFailure(String targetKey, Instant at, String error);
}
