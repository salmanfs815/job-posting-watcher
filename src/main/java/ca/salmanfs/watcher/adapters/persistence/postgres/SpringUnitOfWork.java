package ca.salmanfs.watcher.adapters.persistence.postgres;

import ca.salmanfs.watcher.application.port.UnitOfWork;
import java.util.function.Supplier;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Runs a unit of work in one database transaction; any exception rolls everything back. */
public final class SpringUnitOfWork implements UnitOfWork {

  private final TransactionTemplate transactions;

  public SpringUnitOfWork(PlatformTransactionManager transactionManager) {
    this.transactions = new TransactionTemplate(transactionManager);
  }

  @Override
  public <T> T inTransaction(Supplier<T> work) {
    return transactions.execute(status -> work.get());
  }
}
