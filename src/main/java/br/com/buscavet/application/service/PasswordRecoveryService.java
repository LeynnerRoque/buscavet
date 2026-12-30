package br.com.buscavet.application.service;

import br.com.buscavet.application.dto.AuthDtos.ForgotPasswordRequest;
import br.com.buscavet.application.dto.AuthDtos.GenericAuthMessageResponse;
import br.com.buscavet.application.dto.AuthDtos.ResetPasswordRequest;
import br.com.buscavet.application.dto.AuthDtos.ValidateResetTokenRequest;
import br.com.buscavet.application.dto.AuthDtos.ValidateResetTokenResponse;
import br.com.buscavet.application.exception.RateLimitExceededException;
import br.com.buscavet.domain.model.templates.PasswordResetToken;
import br.com.buscavet.domain.model.templates.RateLimitDecision;
import br.com.buscavet.domain.model.templates.VetAccount;
import br.com.buscavet.domain.port.LoginRateLimiter;
import br.com.buscavet.domain.repository.PasswordResetTokenRepository;
import br.com.buscavet.domain.repository.VetAccountRepository;
import br.com.buscavet.infrastructure.security.PasswordRecoveryRateLimiter;
import io.quarkus.elytron.security.common.BcryptUtil;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.BadRequestException;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Application service for secure Forgot Password / Reset Password flows.
 *
 * Security invariants:
 * - Reuses AuthService.validatePasswordStrength (single source of truth, min 6 / max 128 / 78 blocklist).
 * - Generates 256-bit CSPRNG URL-safe tokens; stores exclusively SHA-256 hex hashes.
 * - Never exposes account existence or OIDC vs local provider type.
 * - OIDC-only accounts (without local password) are never eligible for local password recovery.
 * - Atomic single-use token consumption + password hash update + global session revocation
 *   (vet_accounts.credentials_version increment) inside one transaction.
 * - Never logs raw tokens, token hashes, raw passwords, or password hashes.
 */
@ApplicationScoped
@Slf4j
public class PasswordRecoveryService {

    public static final String GENERIC_FORGOT_MESSAGE =
            "Se existir uma conta elegível com esse e-mail, você receberá instruções para redefinir sua senha.";
    public static final String INVALID_TOKEN_MESSAGE =
            "Link de redefinição inválido ou expirado. Solicite uma nova recuperação de senha.";
    public static final String RESET_SUCCESS_MESSAGE =
            "Senha redefinida com sucesso. Faça login com sua nova senha.";

    private static final Pattern SIMPLE_EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private static final int TOKEN_ENTROPY_BYTES = 32; // 256 bits

    private final VetAccountRepository accountRepository;
    private final PasswordResetTokenRepository tokenRepository;
    private final EmailOutboxService emailOutboxService;
    private final PasswordRecoveryRateLimiter recoveryRateLimiter;
    private final LoginRateLimiter loginRateLimiter;
    private final long tokenTtlSeconds;
    private final long cleanupRetentionSeconds;
    private final SecureRandom secureRandom = new SecureRandom();
    private volatile Clock clock = Clock.systemUTC();

    @Inject
    public PasswordRecoveryService(
            VetAccountRepository accountRepository,
            PasswordResetTokenRepository tokenRepository,
            EmailOutboxService emailOutboxService,
            PasswordRecoveryRateLimiter recoveryRateLimiter,
            LoginRateLimiter loginRateLimiter,
            @ConfigProperty(name = "buscavet.auth.password-reset.ttl-seconds", defaultValue = "1800") long tokenTtlSeconds,
            @ConfigProperty(name = "buscavet.auth.password-reset.cleanup-retention-seconds", defaultValue = "86400") long cleanupRetentionSeconds) {
        this.accountRepository = accountRepository;
        this.tokenRepository = tokenRepository;
        this.emailOutboxService = emailOutboxService;
        this.recoveryRateLimiter = recoveryRateLimiter;
        this.loginRateLimiter = loginRateLimiter;
        this.tokenTtlSeconds = Math.max(60L, tokenTtlSeconds);
        this.cleanupRetentionSeconds = Math.max(300L, cleanupRetentionSeconds);
    }

    public void setClock(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Transactional
    public GenericAuthMessageResponse requestPasswordRecovery(ForgotPasswordRequest request, String clientIp) {
        if (request == null || isBlank(request.email())) {
            throw new BadRequestException("Informe um endereço de e-mail válido.");
        }
        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);
        if (normalizedEmail.length() > 180 || !SIMPLE_EMAIL.matcher(normalizedEmail).matches()) {
            throw new BadRequestException("Informe um endereço de e-mail válido.");
        }

        // Enforce rate limit BEFORE querying the database to prevent account enumeration
        RateLimitDecision decision = recoveryRateLimiter.checkAndConsumeForgot(normalizedEmail, clientIp);
        if (!decision.allowed()) {
            throw new RateLimitExceededException(
                    "Muitas solicitações de recuperação. Aguarde antes de tentar novamente.",
                    decision.retryAfterSeconds()
            );
        }

        Instant now = Instant.now(clock);
        Optional<VetAccount> accountOpt = accountRepository.findByEmail(normalizedEmail);
        if (accountOpt.isEmpty() || !accountOpt.get().hasLocalPassword()) {
            // Symmetric non-blocking cryptographic work to narrow timing delta without blocking threads
            sha256Hex(generateSecureToken());
            log.info("AUTH_PASSWORD_RECOVERY_REQUESTED eligible=false");
            return new GenericAuthMessageResponse(GENERIC_FORGOT_MESSAGE);
        }

        VetAccount account = accountOpt.get();
        tokenRepository.invalidateActiveTokensForUser(account.id(), now);

        String rawToken = generateSecureToken();
        String tokenHash = sha256Hex(rawToken);
        Instant expiresAt = now.plusSeconds(tokenTtlSeconds);

        PasswordResetToken saved = tokenRepository.save(new PasswordResetToken(
                null,
                account.id(),
                tokenHash,
                now,
                expiresAt,
                null,
                null,
                sanitizeIp(clientIp)
        ));

        long ttlMinutes = Math.max(1L, Math.round(tokenTtlSeconds / 60.0));
        emailOutboxService.enqueuePasswordResetEmail(
                saved.id(),
                account.email(),
                account.fullName(),
                rawToken,
                expiresAt,
                ttlMinutes
        );

        log.info("AUTH_PASSWORD_RECOVERY_REQUESTED accountId={} eligible=true", account.id());
        return new GenericAuthMessageResponse(GENERIC_FORGOT_MESSAGE);
    }

    public ValidateResetTokenResponse validateResetToken(ValidateResetTokenRequest request, String clientIp) {
        RateLimitDecision decision = recoveryRateLimiter.checkAndConsumeValidateAttempt(clientIp);
        if (!decision.allowed()) {
            throw new RateLimitExceededException(
                    "Muitas tentativas de validação. Aguarde antes de tentar novamente.",
                    decision.retryAfterSeconds()
            );
        }

        if (request == null || isBlank(request.token())) {
            return new ValidateResetTokenResponse(false);
        }
        String candidate = request.token().trim();
        if (candidate.length() < 16 || candidate.length() > 256) {
            return new ValidateResetTokenResponse(false);
        }

        Instant now = Instant.now(clock);
        String tokenHash = sha256Hex(candidate);
        Optional<PasswordResetToken> tokenOpt = tokenRepository.findByTokenHash(tokenHash);
        if (tokenOpt.isEmpty()) {
            return new ValidateResetTokenResponse(false);
        }
        PasswordResetToken token = tokenOpt.get();
        if (!constantTimeEquals(tokenHash, token.tokenHash()) || !token.isActiveAt(now)) {
            return new ValidateResetTokenResponse(false);
        }

        boolean eligibleAccount = accountRepository.findById(token.userId())
                .map(VetAccount::hasLocalPassword)
                .orElse(false);
        return new ValidateResetTokenResponse(eligibleAccount);
    }

    @Transactional
    public GenericAuthMessageResponse resetPassword(ResetPasswordRequest request, String clientIp) {
        RateLimitDecision decision = recoveryRateLimiter.checkAndConsumeResetAttempt(clientIp);
        if (!decision.allowed()) {
            throw new RateLimitExceededException(
                    "Muitas tentativas de redefinição. Aguarde antes de tentar novamente.",
                    decision.retryAfterSeconds()
            );
        }

        if (request == null || isBlank(request.token()) || isBlank(request.newPassword())) {
            throw new BadRequestException("Token e nova senha são obrigatórios.");
        }

        // Validate password policy BEFORE consuming token (reusing single source of truth)
        AuthService.validatePasswordStrength(request.newPassword());

        String candidateToken = request.token().trim();
        if (candidateToken.length() < 16 || candidateToken.length() > 256) {
            throw new BadRequestException(INVALID_TOKEN_MESSAGE);
        }

        Instant now = Instant.now(clock);
        String tokenHash = sha256Hex(candidateToken);
        PasswordResetToken token = tokenRepository.findByTokenHash(tokenHash)
                .orElseThrow(() -> new BadRequestException(INVALID_TOKEN_MESSAGE));

        if (!constantTimeEquals(tokenHash, token.tokenHash()) || !token.isActiveAt(now)) {
            throw new BadRequestException(INVALID_TOKEN_MESSAGE);
        }

        // Atomic single-use token consumption: guarantees only one concurrent reset can win
        int consumed = tokenRepository.consumeTokenAtomically(tokenHash, now);
        if (consumed != 1) {
            log.warn("AUTH_PASSWORD_RESET_CONFLICT accountId={} reason=token_already_consumed_or_expired", token.userId());
            throw new BadRequestException(INVALID_TOKEN_MESSAGE);
        }

        VetAccount account = accountRepository.findById(token.userId())
                .orElseThrow(() -> new BadRequestException(INVALID_TOKEN_MESSAGE));
        if (!account.hasLocalPassword()) {
            log.warn("AUTH_PASSWORD_RESET_BLOCKED accountId={} reason=oidc_only_account", account.id());
            throw new BadRequestException(INVALID_TOKEN_MESSAGE);
        }

        // Preserve exact password characters (spaces, accents, Unicode, symbols) without trim
        String newPasswordHash = BcryptUtil.bcryptHash(request.newPassword().toCharArray());
        int updatedAccounts = accountRepository.updatePasswordAndIncrementCredentialsVersion(account.id(), newPasswordHash);
        if (updatedAccounts != 1) {
            log.warn("AUTH_PASSWORD_RESET_BLOCKED accountId={} reason=account_not_eligible_for_atomic_update", account.id());
            throw new BadRequestException(INVALID_TOKEN_MESSAGE);
        }

        tokenRepository.invalidateActiveTokensForUser(account.id(), now);
        loginRateLimiter.recordSuccess(account.email(), clientIp);
        emailOutboxService.enqueuePasswordChangedEmail(
                account.id(),
                token.id(),
                account.email(),
                account.fullName()
        );

        long updatedVersion = accountRepository.findById(account.id())
                .map(VetAccount::credentialsVersion)
                .orElse(Math.max(1L, account.credentialsVersion()) + 1L);
        log.info("AUTH_PASSWORD_RESET_SUCCESS accountId={} credentialsVersion={}",
                account.id(), updatedVersion);
        return new GenericAuthMessageResponse(RESET_SUCCESS_MESSAGE);
    }

    @Scheduled(
            every = "${buscavet.auth.password-reset.cleanup-poll-every:1h}",
            concurrentExecution = Scheduled.ConcurrentExecution.SKIP
    )
    public void scheduledCleanupExpiredTokens() {
        long deleted = cleanupExpiredTokens();
        if (deleted > 0) {
            log.info("AUTH_PASSWORD_RESET_TOKENS_CLEANED deleted={}", deleted);
        }
    }

    public long cleanupExpiredTokens() {
        Instant cutoff = Instant.now(clock).minusSeconds(cleanupRetentionSeconds);
        return tokenRepository.deleteExpiredOrConsumedBefore(cutoff);
    }

    public String generateSecureToken() {
        byte[] bytes = new byte[TOKEN_ENTROPY_BYTES];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8)
        );
    }

    private static String sanitizeIp(String clientIp) {
        if (clientIp == null || clientIp.isBlank()) {
            return null;
        }
        String trimmed = clientIp.trim();
        return trimmed.length() > 64 ? trimmed.substring(0, 64) : trimmed;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
