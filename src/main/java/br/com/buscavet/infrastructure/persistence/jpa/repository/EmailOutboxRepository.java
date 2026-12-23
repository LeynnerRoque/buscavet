package br.com.buscavet.infrastructure.persistence.jpa.repository;

import br.com.buscavet.domain.model.enums.EmailOutboxStatus;
import br.com.buscavet.infrastructure.persistence.jpa.entities.EmailOutboxEntity;
import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;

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
}
