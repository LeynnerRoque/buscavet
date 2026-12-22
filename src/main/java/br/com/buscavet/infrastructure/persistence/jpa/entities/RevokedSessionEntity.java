package br.com.buscavet.infrastructure.persistence.jpa.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(
        name = "revoked_sessions",
        indexes = {
                @Index(name = "idx_revoked_sessions_sid", columnList = "session_id", unique = true),
                @Index(name = "idx_revoked_sessions_account", columnList = "account_id"),
                @Index(name = "idx_revoked_sessions_expires", columnList = "expires_at")
        }
)
public class RevokedSessionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(name = "session_id", nullable = false, unique = true, length = 128)
    public String sessionId;

    @Column(name = "account_id", nullable = false)
    public Long accountId;

    @Column(name = "revoked_at", nullable = false)
    public Instant revokedAt;

    @Column(name = "expires_at", nullable = false)
    public Instant expiresAt;
}
