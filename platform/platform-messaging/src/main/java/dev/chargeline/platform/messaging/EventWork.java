package dev.chargeline.platform.messaging;

import dev.chargeline.platform.core.TenantContext;
import dev.chargeline.platform.web.TenantDirectory;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.support.TransactionTemplate;

final class EventWork {

  private static final UUID NOBODY = new UUID(0, 0);

  private final Inbox inbox;
  private final TransactionTemplate transaction;
  private final TenantDirectory tenants;
  private final Set<UUID> known = ConcurrentHashMap.newKeySet();

  EventWork(Inbox inbox, TransactionTemplate transaction, TenantDirectory tenants) {
    this.inbox = inbox;
    this.transaction = transaction;
    this.tenants = tenants;
  }

  void process(EventConsumer consumer, UUID tenant, List<Envelope> events) {
    requireKnown(tenant);
    TenantContext.call(
        tenant,
        () -> {
          transaction.executeWithoutResult(
              status -> {
                Set<UUID> unseen =
                    inbox.unseen(consumer.name(), events.stream().map(Envelope::id).toList());
                List<Envelope> fresh =
                    events.stream().filter(event -> unseen.remove(event.id())).toList();
                if (!fresh.isEmpty()) {
                  consumer.handle(fresh);
                }
              });
          return null;
        });
  }

  void process(JobWorker worker, Envelope job) {
    requireKnown(job.tenantId());
    TenantContext.call(
        job.tenantId(),
        () -> {
          worker.handle(job);
          return null;
        });
  }

  boolean isOutage(RuntimeException failure) {
    return failure instanceof CannotCreateTransactionException
        || lostItsConnection(failure) && !databaseAnswers();
  }

  private static boolean lostItsConnection(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof DataAccessResourceFailureException
          || cause instanceof CannotCreateTransactionException
          || cause instanceof SQLException sql
              && sql.getSQLState() != null
              && sql.getSQLState().startsWith("08")) {
        return true;
      }
    }
    return false;
  }

  private boolean databaseAnswers() {
    try {
      tenants.exists(NOBODY);
      return true;
    } catch (RuntimeException away) {
      return false;
    }
  }

  boolean knows(UUID tenant) {
    if (!known.contains(tenant)) {
      if (!tenants.exists(tenant)) {
        return false;
      }
      known.add(tenant);
    }
    return true;
  }

  private void requireKnown(UUID tenant) {
    if (!knows(tenant)) {
      throw new TenantUnknown(tenant);
    }
  }
}
