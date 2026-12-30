package br.com.buscavet.infrastructure.persistence.jpa.repository;

import br.com.buscavet.domain.model.enums.EmailOutboxStatus;
import br.com.buscavet.infrastructure.persistence.jpa.entities.EmailOutboxEntity;
import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import org.hibernate.Timeouts;

import java.time.Instant;
import java.util.List;

@ApplicationScoped
public class EmailOutboxRepository implements PanacheRepositoryBase<EmailOutboxEntity, Long> {

    public boolean existsByIdempotencyKey(String idempotencyKey) {
        return count("idempotencyKey", idempotencyKey) > 0;
    }

    public List<EmailOutboxEntity> findDueBatch(Instant now, int limit) {
        return find(
                "status = ?1 and nextAttemptAt <= ?2 order by id asc",
                EmailOutboxStatus.PENDING,
                now
        ).page(0, Math.max(1, limit)).list();
    }

    /**
     * Selects due PENDING rows AND orphaned PROCESSING rows whose processing lease has expired,
     * with PESSIMISTIC_WRITE + SKIP LOCKED so concurrent workers across multiple application
     * instances never process the same outbox item simultaneously.
     */
    public List<EmailOutboxEntity> findDueBatchForUpdateSkipLocked(Instant now, int limit) {
        return getEntityManager()
                .createQuery(
                        "select e from EmailOutboxEntity e "
                                + "where (e.status = :pending or e.status = :processing) "
                                + "and e.nextAttemptAt <= :now "
                                + "order by e.id asc",
                        EmailOutboxEntity.class
                )
                .setParameter("pending", EmailOutboxStatus.PENDING)
                .setParameter("processing", EmailOutboxStatus.PROCESSING)
                .setParameter("now", now)
                .setMaxResults(Math.max(1, limit))
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .setHint("jakarta.persistence.lock.timeout", Timeouts.SKIP_LOCKED_MILLI)
                .getResultList();
    }
}
