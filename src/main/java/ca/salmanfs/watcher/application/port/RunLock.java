package ca.salmanfs.watcher.application.port;

import java.util.Optional;

/** Guards against overlapping runs. */
public interface RunLock {

  /** Returns a held lock, or empty when another run already holds it. Never blocks. */
  Optional<Held> tryAcquire();

  /** A held lock; closing it releases the lock. */
  interface Held extends AutoCloseable {
    @Override
    void close();
  }
}
