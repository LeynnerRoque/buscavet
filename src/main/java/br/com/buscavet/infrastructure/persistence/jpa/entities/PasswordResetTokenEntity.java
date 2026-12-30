package br.com.buscavet.infrastructure.persistence.jpa.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;

/**
 * Stores hashed one-time password reset tokens (SHA-256 hex, never plaintext).
 */
@Entity
@Table(
        name = "password_reset_tokens",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_prt_token_hash", columnNames = "token_hash")
        },
        indexes = {
                @Index(name = "idx_prt_user_active", columnList = "user_id, used_at, invalidated_at, expires_at"),
                @Index(name = "idx_prt_expires_at", columnList = "expires_at")
        }
)
public class PasswordResetTokenEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(name = "user_id", nullable = false)
    public Long userId;

    @Column(name = "token_hash", nullable = false, length = 64)
    public String tokenHash;

    @Column(name = "created_at", nullable = false)
    public Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    public Instant expiresAt;

    @Column(name = "used_at")
    public Instant usedAt;

    @Column(name = "invalidated_at")
    public Instant invalidatedAt;

    @Column(name = "request_ip", length = 64)
    public String requestIp;
}
