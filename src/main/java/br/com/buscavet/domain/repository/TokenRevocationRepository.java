package br.com.buscavet.domain.repository;

import java.time.Instant;

/**
 * Porta de domínio para revogação server-side de tokens de sessão (jti).
 * Permite invalidação imediata no logout, inclusive em arquiteturas com múltiplas instâncias.
 */
public interface TokenRevocationRepository {
    void revoke(String jti, Instant expiresAt);

    boolean isRevoked(String jti);

    void purgeExpired(Instant now);
}
