package ca.salmanfs.watcher.application.port;

import java.time.Instant;

/** Tracks the health of each watched board across runs. */
public interface WatchTargetStateRepository {

  /**
   * The validators of the board's last complete listing, or {@link Validators#NONE} if there are
   * none or that listing was read before {@code notBefore}.
   */
  Validators findValidators(String targetKey, Instant notBefore);

  /** Records a complete listing and its validators, and resets the consecutive-failure count. */
  void recordComplete(String targetKey, Instant at, Validators validators);

  /**
   * Records a listing that was read only in part. Forgets the validators: a later "not modified"
   * would refer to a listing whose closures were never checked.
   */
  void recordIncomplete(String targetKey, Instant at);

  /** Records that the board has not changed, keeping its validators and their age. */
  void recordNotModified(String targetKey, Instant at);

  /** Records a failed fetch and increments the consecutive-failure count. */
  void recordFailure(String targetKey, Instant at, String error);
}
