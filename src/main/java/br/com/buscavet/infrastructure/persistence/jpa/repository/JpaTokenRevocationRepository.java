package br.com.buscavet.infrastructure.persistence.jpa.repository;

import br.com.buscavet.domain.repository.TokenRevocationRepository;
import br.com.buscavet.infrastructure.persistence.jpa.entities.RevokedTokenEntity;
import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@ApplicationScoped
public class JpaTokenRevocationRepository
        implements TokenRevocationRepository, PanacheRepositoryBase<RevokedTokenEntity, String> {

    // Cache local de leitura rápida sincronizado com persistência JPA (suporta múltiplas instâncias via banco)
    private final Map<String, Instant> localCache = new ConcurrentHashMap<>();

    @Override
    @Transactional
    public void revoke(String jti, Instant expiresAt) {
        if (jti == null || jti.isBlank()) {
            return;
        }
        Instant effectiveExpiry = expiresAt != null ? expiresAt : Instant.now().plusSeconds(86400);
        localCache.put(jti, effectiveExpiry);
        if (findById(jti) == null) {
            RevokedTokenEntity entity = new RevokedTokenEntity();
            entity.jti = jti;
            entity.expiresAt = effectiveExpiry;
            entity.revokedAt = Instant.now();
            persist(entity);
        }
    }

    @Override
    public boolean isRevoked(String jti) {
        if (jti == null || jti.isBlank()) {
            return true;
        }
        Instant cached = localCache.get(jti);
        if (cached != null) {
            if (cached.isAfter(Instant.now())) {
                return true;
            }
            localCache.remove(jti);
        }
        RevokedTokenEntity entity = findById(jti);
        if (entity == null) {
            return false;
        }
        if (entity.expiresAt != null && entity.expiresAt.isAfter(Instant.now())) {
            localCache.put(jti, entity.expiresAt);
            return true;
        }
        return false;
    }

    @Override
    @Transactional
    public void purgeExpired(Instant now) {
        Instant cutoff = now != null ? now : Instant.now();
        localCache.entrySet().removeIf(entry -> entry.getValue().isBefore(cutoff));
        delete("expiresAt < ?1", cutoff);
    }
}
