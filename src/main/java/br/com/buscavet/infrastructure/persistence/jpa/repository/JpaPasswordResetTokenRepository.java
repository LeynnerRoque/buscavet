package br.com.buscavet.infrastructure.persistence.jpa.repository;

import br.com.buscavet.domain.model.templates.PasswordResetToken;
import br.com.buscavet.domain.repository.PasswordResetTokenRepository;
import br.com.buscavet.infrastructure.persistence.jpa.entities.PasswordResetTokenEntity;
import io.quarkus.hibernate.orm.panache.PanacheRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.util.Optional;

@ApplicationScoped
public class JpaPasswordResetTokenRepository implements PasswordResetTokenRepository {

    private final PasswordResetTokenPanacheRepo panacheRepo;

    @Inject
    public JpaPasswordResetTokenRepository(PasswordResetTokenPanacheRepo panacheRepo) {
        this.panacheRepo = panacheRepo;
    }

    @Override
    @Transactional
    public PasswordResetToken save(PasswordResetToken token) {
        PasswordResetTokenEntity entity = token.id() != null
                ? Optional.ofNullable(panacheRepo.findById(token.id())).orElseGet(PasswordResetTokenEntity::new)
                : new PasswordResetTokenEntity();
        entity.userId = token.userId();
        entity.tokenHash = token.tokenHash();
        entity.createdAt = token.createdAt();
        entity.expiresAt = token.expiresAt();
        entity.usedAt = token.usedAt();
        entity.invalidatedAt = token.invalidatedAt();
        entity.requestIp = token.requestIp();
        panacheRepo.persist(entity);
        panacheRepo.flush();
        return toDomain(entity);
    }

    @Override
    public Optional<PasswordResetToken> findByTokenHash(String tokenHash) {
        if (tokenHash == null || tokenHash.isBlank()) {
            return Optional.empty();
        }
        return panacheRepo.find("tokenHash = ?1", tokenHash)
                .firstResultOptional()
                .map(this::toDomain);
    }

    @Override
    @Transactional
    public int invalidateActiveTokensForUser(Long userId, Instant now) {
        if (userId == null || now == null) {
            return 0;
        }
        return panacheRepo.update(
                "invalidatedAt = ?1 where userId = ?2 and usedAt is null and invalidatedAt is null and expiresAt > ?1",
                now,
                userId
        );
    }

    @Override
    @Transactional
    public int consumeTokenAtomically(String tokenHash, Instant now) {
        if (tokenHash == null || tokenHash.isBlank() || now == null) {
            return 0;
        }
        return panacheRepo.update(
                "usedAt = ?1 where tokenHash = ?2 and usedAt is null and invalidatedAt is null and expiresAt > ?1",
                now,
                tokenHash
        );
    }

    @Override
    @Transactional
    public long deleteExpiredOrConsumedBefore(Instant cutoff) {
        if (cutoff == null) {
            return 0L;
        }
        return panacheRepo.delete(
                "expiresAt < ?1 or (usedAt is not null and usedAt < ?1) or (invalidatedAt is not null and invalidatedAt < ?1)",
                cutoff
        );
    }

    private PasswordResetToken toDomain(PasswordResetTokenEntity e) {
        return new PasswordResetToken(
                e.id,
                e.userId,
                e.tokenHash,
                e.createdAt,
                e.expiresAt,
                e.usedAt,
                e.invalidatedAt,
                e.requestIp
        );
    }

    @ApplicationScoped
    public static class PasswordResetTokenPanacheRepo implements PanacheRepository<PasswordResetTokenEntity> {
    }
}
