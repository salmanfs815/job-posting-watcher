package ca.salmanfs.watcher.application.port;

import java.util.function.Supplier;

/** Runs work atomically: everything inside commits together or not at all. */
public interface UnitOfWork {
  <T> T inTransaction(Supplier<T> work);
}
