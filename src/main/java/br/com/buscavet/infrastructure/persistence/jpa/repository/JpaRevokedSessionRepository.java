package br.com.buscavet.infrastructure.persistence.jpa.repository;

import br.com.buscavet.domain.repository.RevokedSessionRepository;
import br.com.buscavet.infrastructure.persistence.jpa.entities.RevokedSessionEntity;
import io.quarkus.hibernate.orm.panache.PanacheRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.time.Instant;

@ApplicationScoped
public class JpaRevokedSessionRepository implements RevokedSessionRepository {

    private final RevokedSessionPanacheRepo panacheRepo;

    @Inject
    public JpaRevokedSessionRepository(RevokedSessionPanacheRepo panacheRepo) {
        this.panacheRepo = panacheRepo;
    }

    @Override
    @Transactional
    public void revoke(String sessionId, Long accountId, Instant revokedAt, Instant expiresAt) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        boolean exists = panacheRepo.count("sessionId = ?1", sessionId) > 0;
        if (exists) {
            return;
        }
        RevokedSessionEntity entity = new RevokedSessionEntity();
        entity.sessionId = sessionId;
        entity.accountId = accountId != null ? accountId : 0L;
        entity.revokedAt = revokedAt != null ? revokedAt : Instant.now();
        entity.expiresAt = expiresAt != null ? expiresAt : entity.revokedAt.plusSeconds(86400);
        panacheRepo.persist(entity);
        panacheRepo.flush();
    }

    @Override
    public boolean isRevoked(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return false;
        }
        return panacheRepo.count("sessionId = ?1", sessionId) > 0;
    }

    @Override
    @Transactional
    public long deleteExpiredBefore(Instant cutoff) {
        if (cutoff == null) {
            return 0L;
        }
        return panacheRepo.delete("expiresAt < ?1", cutoff);
    }

    @ApplicationScoped
    public static class RevokedSessionPanacheRepo implements PanacheRepository<RevokedSessionEntity> {
    }
}
