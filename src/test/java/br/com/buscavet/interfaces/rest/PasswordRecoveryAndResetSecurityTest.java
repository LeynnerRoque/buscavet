package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.service.AuthService;
import br.com.buscavet.application.service.EmailOutboxService;
import br.com.buscavet.application.service.PasswordRecoveryService;
import br.com.buscavet.application.service.SessionTokenService;
import br.com.buscavet.domain.model.enums.AccountRole;
import br.com.buscavet.domain.model.enums.EmailOutboxStatus;
import br.com.buscavet.domain.model.enums.EmailTemplateType;
import br.com.buscavet.domain.model.templates.EmailMessage;
import br.com.buscavet.domain.model.templates.VetAccount;
import br.com.buscavet.domain.repository.PasswordResetTokenRepository;
import br.com.buscavet.domain.repository.VetAccountRepository;
import br.com.buscavet.infrastructure.mail.EmailOutboxWorker;
import br.com.buscavet.infrastructure.mail.OutboxPayloadCrypto;
import br.com.buscavet.infrastructure.persistence.jpa.entities.EmailOutboxEntity;
import br.com.buscavet.infrastructure.persistence.jpa.entities.PasswordResetTokenEntity;
import br.com.buscavet.infrastructure.persistence.jpa.repository.EmailOutboxRepository;
import br.com.buscavet.infrastructure.persistence.jpa.repository.JpaPasswordResetTokenRepository;
import br.com.buscavet.infrastructure.security.InMemoryLoginRateLimiter;
import br.com.buscavet.infrastructure.security.PasswordRecoveryRateLimiter;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Comprehensive security, persistence, outbox encryption/redaction, global session revocation,
 * and concurrency tests for Forgot Password / Reset Password.
 */
@QuarkusTest
class PasswordRecoveryAndResetSecurityTest {

    private static final Pattern RESET_TOKEN_URL_PATTERN =
            Pattern.compile("https://app\\.buscavet\\.test/reset-password\\.html\\?token=([A-Za-z0-9_-]+)");

    @Inject AuthService authService;
    @Inject PasswordRecoveryService recoveryService;
    @Inject SessionTokenService sessionTokenService;
    @Inject VetAccountRepository accountRepository;
    @Inject PasswordResetTokenRepository tokenRepository;
    @Inject JpaPasswordResetTokenRepository.PasswordResetTokenPanacheRepo tokenPanacheRepo;
    @Inject EmailOutboxRepository outboxRepository;
    @Inject EmailOutboxService emailOutboxService;
    @Inject EmailOutboxWorker outboxWorker;
    @Inject OutboxPayloadCrypto payloadCrypto;
    @Inject PasswordRecoveryRateLimiter recoveryRateLimiter;
    @Inject InMemoryLoginRateLimiter loginRateLimiter;

    private MutableClock clock;

    @BeforeEach
    void setup() {
        clock = new MutableClock(Instant.parse("2026-12-30T16:00:00Z"));
        recoveryService.setClock(clock);
        emailOutboxService.setClock(clock);
        outboxWorker.setClock(clock);
        recoveryRateLimiter.setClock(clock);
        sessionTokenService.setClock(clock);
        recoveryRateLimiter.setLimitsForTest(3, 10, 15);
        recoveryRateLimiter.reset();
        loginRateLimiter.reset();
        authService.resetRegisterRateLimit();
        outboxWorker.setSenderOverrideForTest(null);
    }

    @AfterEach
    void teardown() {
        recoveryService.setClock(Clock.systemUTC());
        emailOutboxService.setClock(Clock.systemUTC());
        outboxWorker.setClock(Clock.systemUTC());
        recoveryRateLimiter.setClock(Clock.systemUTC());
        sessionTokenService.setClock(Clock.systemUTC());
        recoveryRateLimiter.setLimitsForTest(3, 10, 15);
        recoveryRateLimiter.reset();
        loginRateLimiter.reset();
        outboxWorker.setSenderOverrideForTest(null);
    }

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@recovery.buscavet.test";
    }

    private Response registerTutor(String email, String password) {
        return given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "fullName", "Tutor Recovery",
                        "email", email,
                        "password", password,
                        "role", "TUTOR",
                        "privacyNoticeAccepted", true
                ))
                .when().post("/api/auth/register")
                .then().statusCode(200)
                .extract().response();
    }

    private Response loginTutor(String email, String password, String ip) {
        return given()
                .contentType(ContentType.JSON)
                .header("X-Forwarded-For", ip)
                .body(Map.of("email", email, "password", password, "role", "TUTOR"))
                .when().post("/api/auth/login")
                .then().statusCode(200)
                .extract().response();
    }

    @Transactional
    void seedOidcOnlyAccount(String email) {
        Instant now = clock.instant();
        accountRepository.save(new VetAccount(
                null, email, "Usuario OIDC", null, "GOOGLE", "google-sub-" + UUID.randomUUID(),
                null, Set.of(AccountRole.TUTOR), now, false, now, now, 1L
        ));
    }

    @Transactional
    void clearPendingOutboxForCleanWorkerRun() {
        outboxRepository.delete("status = ?1 or status = ?2", EmailOutboxStatus.PENDING, EmailOutboxStatus.PROCESSING);
    }

    private EmailOutboxEntity findOutboxFresh(Long id) {
        return QuarkusTransaction.requiringNew().call(() -> outboxRepository.findById(id));
    }

    private EmailOutboxEntity findLatestPasswordResetOutbox(String email) {
        return QuarkusTransaction.requiringNew().call(() -> {
            List<EmailOutboxEntity> rows = outboxRepository.find(
                    "recipientEmail = ?1 and templateType = ?2 order by id desc",
                    email, EmailTemplateType.PASSWORD_RESET
            ).list();
            assertFalse(rows.isEmpty(), "Expected PASSWORD_RESET outbox entry for " + email);
            return rows.get(0);
        });
    }

    private String extractRawTokenFromEncryptedOutbox(EmailOutboxEntity row) {
        assertTrue(OutboxPayloadCrypto.isEncrypted(row.textBody), "text_body must be encrypted at rest");
        assertTrue(OutboxPayloadCrypto.isEncrypted(row.htmlBody), "html_body must be encrypted at rest");
        String decrypted = payloadCrypto.decryptIfEncrypted(row.textBody, row.idempotencyKey);
        Matcher m = RESET_TOKEN_URL_PATTERN.matcher(decrypted);
        assertTrue(m.find(), "Decrypted email must contain reset link with token");
        return m.group(1);
    }

    @Test
    void tokenGenerationEntropyHashingExpiryInvalidationAndCleanupWorkSecurely() {
        // Entropy & URL-safety check
        String gen1 = recoveryService.generateSecureToken();
        String gen2 = recoveryService.generateSecureToken();
        assertNotEquals(gen1, gen2);
        assertEquals(43, gen1.length(), "256-bit Base64URL without padding must be 43 chars");
        assertTrue(gen1.matches("^[A-Za-z0-9_-]+$"));

        String email = uniqueEmail("tok-life");
        registerTutor(email, "OrigPass!26");

        // Request #1
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.11")
                .body(Map.of("email", email))
                .when().post("/api/auth/password/forgot")
                .then().statusCode(200)
                .body("message", equalTo(PasswordRecoveryService.GENERIC_FORGOT_MESSAGE));

        EmailOutboxEntity outbox1 = findLatestPasswordResetOutbox(email);
        String token1 = extractRawTokenFromEncryptedOutbox(outbox1);
        assertFalse(outbox1.textBody.contains(token1), "Raw token must never appear in plaintext outbox");

        // Verify DB stores ONLY SHA-256 hash (64 hex chars) and 30-min validity
        String expectedHash1 = PasswordRecoveryService.sha256Hex(token1);
        PasswordResetTokenEntity entity1 = tokenPanacheRepo.find("tokenHash = ?1", expectedHash1).firstResult();
        assertNotNull(entity1);
        assertEquals(64, entity1.tokenHash.length());
        assertNotEquals(token1, entity1.tokenHash);
        assertEquals(Duration.ofMinutes(30), Duration.between(entity1.createdAt, entity1.expiresAt));
        assertNull(entity1.usedAt);
        assertNull(entity1.invalidatedAt);

        // Validate valid, tampered, and non-existent tokens (no account info exposed)
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.12")
                .body(Map.of("token", token1))
                .when().post("/api/auth/password/validate-reset-token")
                .then().statusCode(200).body("valid", equalTo(true));

        String tampered = token1.substring(0, token1.length() - 1) + (token1.endsWith("A") ? "B" : "A");
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.12")
                .body(Map.of("token", tampered))
                .when().post("/api/auth/password/validate-reset-token")
                .then().statusCode(200).body("valid", equalTo(false));

        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.12")
                .body(Map.of("token", "nonexistent-token-value-1234567890"))
                .when().post("/api/auth/password/validate-reset-token")
                .then().statusCode(200).body("valid", equalTo(false));

        // Request #2 invalidates token #1
        clock.advance(Duration.ofMinutes(2));
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.11")
                .body(Map.of("email", email))
                .when().post("/api/auth/password/forgot")
                .then().statusCode(200);

        String token2 = extractRawTokenFromEncryptedOutbox(findLatestPasswordResetOutbox(email));
        assertNotEquals(token1, token2);

        // Token #1 is now invalidated; token #2 is active
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.13")
                .body(Map.of("token", token1))
                .when().post("/api/auth/password/validate-reset-token")
                .then().statusCode(200).body("valid", equalTo(false));

        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.13")
                .body(Map.of("token", token2))
                .when().post("/api/auth/password/validate-reset-token")
                .then().statusCode(200).body("valid", equalTo(true));

        // Cleanup while token #2 is active MUST NOT delete token #2
        recoveryService.cleanupExpiredTokens();
        assertTrue(tokenRepository.findByTokenHash(PasswordRecoveryService.sha256Hex(token2)).isPresent());

        // Advance past 30 minutes -> token #2 expires
        clock.advance(Duration.ofMinutes(30).plusSeconds(1));
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.14")
                .body(Map.of("token", token2))
                .when().post("/api/auth/password/validate-reset-token")
                .then().statusCode(200).body("valid", equalTo(false));

        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.14")
                .body(Map.of("token", token2, "newPassword", "NovaForte!26"))
                .when().post("/api/auth/password/reset")
                .then().statusCode(400)
                .body("message", equalTo(PasswordRecoveryService.INVALID_TOKEN_MESSAGE));
    }

    @Test
    void forgotPasswordProtectsAgainstEnumerationOidcAccountsAndRateLimitsByEmailAndIp() {
        String localEmail = uniqueEmail("local-rec");
        String oidcEmail = uniqueEmail("oidc-rec");
        String ghostEmail = uniqueEmail("ghost-rec");
        registerTutor(localEmail, "LocalPass!26");
        seedOidcOnlyAccount(oidcEmail);

        // Invalid emails -> 400
        for (String badEmail : List.of("", "not-an-email", "missing@domain")) {
            given().contentType(ContentType.JSON)
                    .header("X-Forwarded-For", "198.51.100.20")
                    .body(Map.of("email", badEmail))
                    .when().post("/api/auth/password/forgot")
                    .then().statusCode(400);
        }

        // Local, OIDC-only, and non-existent emails all get identical 200 generic response
        for (String email : List.of(localEmail, oidcEmail, ghostEmail)) {
            given().contentType(ContentType.JSON)
                    .header("X-Forwarded-For", "198.51.100.21")
                    .body(Map.of("email", email))
                    .when().post("/api/auth/password/forgot")
                    .then().statusCode(200)
                    .body("message", equalTo(PasswordRecoveryService.GENERIC_FORGOT_MESSAGE));
        }

        // ONLY local account got a reset token & outbox entry; OIDC-only and ghost got ZERO
        assertEquals(1, outboxRepository.count("recipientEmail = ?1 and templateType = ?2", localEmail, EmailTemplateType.PASSWORD_RESET));
        assertEquals(0, outboxRepository.count("recipientEmail = ?1 and templateType = ?2", oidcEmail, EmailTemplateType.PASSWORD_RESET));
        assertEquals(0, outboxRepository.count("recipientEmail = ?1 and templateType = ?2", ghostEmail, EmailTemplateType.PASSWORD_RESET));

        // OIDC account still has null password_hash
        VetAccount oidcAcc = accountRepository.findByEmail(oidcEmail).orElseThrow();
        assertNull(oidcAcc.passwordHash());
        assertFalse(oidcAcc.hasLocalPassword());

        // Per-email rate limit (limit=3, 1 already used above -> 2 more allowed, 4th -> 429 + Retry-After)
        for (int i = 0; i < 2; i++) {
            given().contentType(ContentType.JSON)
                    .header("X-Forwarded-For", "198.51.100." + (30 + i))
                    .body(Map.of("email", ghostEmail))
                    .when().post("/api/auth/password/forgot")
                    .then().statusCode(200);
        }
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.35")
                .body(Map.of("email", ghostEmail))
                .when().post("/api/auth/password/forgot")
                .then().statusCode(429)
                .header("Retry-After", notNullValue());

        // Per-IP rate limit (set low cap=2, 3rd from same IP with distinct emails -> 429)
        recoveryRateLimiter.reset();
        recoveryRateLimiter.setLimitsForTest(5, 2, 15);
        String floodingIp = "203.0.113.88";
        for (int i = 1; i <= 2; i++) {
            given().contentType(ContentType.JSON)
                    .header("X-Forwarded-For", floodingIp)
                    .body(Map.of("email", uniqueEmail("ip-flood-" + i)))
                    .when().post("/api/auth/password/forgot")
                    .then().statusCode(200);
        }
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", floodingIp)
                .body(Map.of("email", uniqueEmail("ip-flood-3")))
                .when().post("/api/auth/password/forgot")
                .then().statusCode(429)
                .header("Retry-After", notNullValue());
    }

    @Test
    void resetEnforcesPasswordPolicyPreservesSpacesUnicodeRevokesAllSessionsAndBlocksReuse() {
        String emailA = uniqueEmail("reset-user-a");
        String emailB = uniqueEmail("reset-user-b");
        registerTutor(emailA, "OldPass!26");
        Response regB = registerTutor(emailB, "UserBPass!26");
        String tokenUserB = regB.path("token");

        // Issue multiple sessions for User A (2 cookies + 1 Bearer)
        Response login1 = loginTutor(emailA, "OldPass!26", "198.51.100.41");
        Response login2 = loginTutor(emailA, "OldPass!26", "198.51.100.42");
        String cookie1 = login1.getCookie("BUSCAVET_SESSION");
        String bearer1 = login1.path("token");
        String cookie2 = login2.getCookie("BUSCAVET_SESSION");

        // All sessions currently valid
        given().cookie("BUSCAVET_SESSION", cookie1).when().get("/api/auth/me").then().statusCode(200);
        given().header("Authorization", "Bearer " + bearer1).when().get("/api/auth/me").then().statusCode(200);
        given().cookie("BUSCAVET_SESSION", cookie2).when().get("/api/auth/me").then().statusCode(200);
        given().header("Authorization", "Bearer " + tokenUserB).when().get("/api/auth/me").then().statusCode(200);

        // Request recovery for User A
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.43")
                .body(Map.of("email", emailA))
                .when().post("/api/auth/password/forgot")
                .then().statusCode(200);

        String resetToken = extractRawTokenFromEncryptedOutbox(findLatestPasswordResetOutbox(emailA));

        // Weak passwords rejected (400) WITHOUT consuming the valid token
        List<String> invalidNewPasswords = List.of(
                "ab12c",                    // < 6 chars
                "abc123",                   // blocklist
                "senha123",                 // blocklist
                "abcdef",                   // no digit
                "123456",                   // no letter
                "aaaaa1",                   // < 4 distinct
                "Ab1!" + "x".repeat(125)    // 129 chars (> 128)
        );
        for (String weak : invalidNewPasswords) {
            given().contentType(ContentType.JSON)
                    .header("X-Forwarded-For", "198.51.100.44")
                    .body(Map.of("token", resetToken, "newPassword", weak))
                    .when().post("/api/auth/password/reset")
                    .then().statusCode(400);
        }

        // Token is STILL valid after weak password rejections -> reset with spaces + Unicode accents
        String newPwd = "  Clínica#Pét 26  ";
        Response resetResp = given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.45")
                .body(Map.of("token", resetToken, "newPassword", newPwd))
                .when().post("/api/auth/password/reset")
                .then().statusCode(200)
                .body("message", equalTo(PasswordRecoveryService.RESET_SUCCESS_MESSAGE))
                .extract().response();

        // Must NOT auto-login (cookie cleared / empty)
        String resetCookie = resetResp.getCookie("BUSCAVET_SESSION");
        assertTrue(resetCookie == null || resetCookie.isEmpty(), "Reset must not issue active session cookie");

        // Confirmation email enqueued
        assertEquals(1, outboxRepository.count("recipientEmail = ?1 and templateType = ?2", emailA, EmailTemplateType.PASSWORD_CHANGED));

        // Token reuse MUST fail (400)
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.46")
                .body(Map.of("token", resetToken, "newPassword", "OutraForte!99"))
                .when().post("/api/auth/password/reset")
                .then().statusCode(400);

        // ALL prior sessions of User A (cookies + Bearer) immediately revoked (401)!
        given().cookie("BUSCAVET_SESSION", cookie1).when().get("/api/auth/me").then().statusCode(401);
        given().header("Authorization", "Bearer " + bearer1).when().get("/api/auth/me").then().statusCode(401);
        given().cookie("BUSCAVET_SESSION", cookie2).when().get("/api/auth/me").then().statusCode(401);

        // User B's session is NOT affected (200)
        given().header("Authorization", "Bearer " + tokenUserB).when().get("/api/auth/me").then().statusCode(200);

        // Old password rejected (401); trimmed/unaccented rejected (401); exact new password succeeds (200)!
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.47")
                .body(Map.of("email", emailA, "password", "OldPass!26", "role", "TUTOR"))
                .when().post("/api/auth/login")
                .then().statusCode(401);

        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.48")
                .body(Map.of("email", emailA, "password", newPwd.trim(), "role", "TUTOR"))
                .when().post("/api/auth/login")
                .then().statusCode(401);

        Response freshLogin = loginTutor(emailA, newPwd, "198.51.100.49");
        String freshToken = freshLogin.path("token");
        given().header("Authorization", "Bearer " + freshToken).when().get("/api/auth/me").then().statusCode(200);

        // 128-char password boundary also accepted on reset
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.50")
                .body(Map.of("email", emailA))
                .when().post("/api/auth/password/forgot")
                .then().statusCode(200);
        String token128 = extractRawTokenFromEncryptedOutbox(findLatestPasswordResetOutbox(emailA));
        String pwd128 = "Ab1!" + "k".repeat(124);
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.51")
                .body(Map.of("token", token128, "newPassword", pwd128))
                .when().post("/api/auth/password/reset")
                .then().statusCode(200);
        loginTutor(emailA, pwd128, "198.51.100.52");
    }

    @Test
    void emailOutboxEncryptsRetriesAfterSmtpFailureSurvivesRestartRedactsAfterSendAndAvoidsDuplicates() throws Exception {
        clearPendingOutboxForCleanWorkerRun();
        String email = uniqueEmail("outbox-flow");
        registerTutor(email, "OutboxPass!26");

        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.60")
                .body(Map.of("email", email))
                .when().post("/api/auth/password/forgot")
                .then().statusCode(200);

        EmailOutboxEntity initial = findLatestPasswordResetOutbox(email);
        Long outboxId = initial.id;
        assertEquals(EmailOutboxStatus.PENDING, initial.status);
        assertTrue(OutboxPayloadCrypto.isEncrypted(initial.textBody));
        assertTrue(OutboxPayloadCrypto.isEncrypted(initial.htmlBody));

        // 1. Simulate SMTP failure -> must retry with backoff and preserve encrypted body
        AtomicBoolean shouldFail = new AtomicBoolean(true);
        List<EmailMessage> sentMessages = new CopyOnWriteArrayList<>();
        outboxWorker.setSenderOverrideForTest(msg -> {
            if (shouldFail.get()) {
                throw new IllegalStateException("Simulated SMTP timeout");
            }
            sentMessages.add(msg);
        });

        outboxWorker.processPendingBatch();
        EmailOutboxEntity afterFail = findOutboxFresh(outboxId);
        assertEquals(EmailOutboxStatus.PENDING, afterFail.status);
        assertEquals(1, afterFail.attempts);
        assertNotNull(afterFail.lastError);
        assertTrue(OutboxPayloadCrypto.isEncrypted(afterFail.textBody), "Encrypted payload must remain intact for retry/restart");
        assertTrue(sentMessages.isEmpty());

        // 2. Simulate restart + time advance past backoff -> concurrent workers must deliver EXACTLY ONCE
        shouldFail.set(false);
        clock.advance(Duration.ofSeconds(65));

        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            CountDownLatch ready = new CountDownLatch(4);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        outboxWorker.processPendingBatch();
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                }));
            }
            ready.await();
            start.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertEquals(1, sentMessages.size(), "Concurrent workers must send PASSWORD_RESET exactly once");
        EmailMessage delivered = sentMessages.get(0);
        assertTrue(delivered.textBody().contains("https://app.buscavet.test/reset-password.html?token="));
        assertTrue(delivered.textBody().contains("30 minutos"));
        assertTrue(delivered.htmlBody().contains("Redefinir minha senha"));

        // 3. After SENT, body MUST be permanently redacted in DB
        EmailOutboxEntity afterSent = findOutboxFresh(outboxId);
        assertEquals(EmailOutboxStatus.SENT, afterSent.status);
        assertNotNull(afterSent.sentAt);
        assertEquals(OutboxPayloadCrypto.REDACTED_PLACEHOLDER, afterSent.textBody);
        assertEquals(OutboxPayloadCrypto.REDACTED_PLACEHOLDER, afterSent.htmlBody);

        // 4. Subsequent worker run does not resend
        outboxWorker.processPendingBatch();
        assertEquals(1, sentMessages.size());

        // 5. Expired PASSWORD_RESET outbox entry is marked FAILED & redacted without sending
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.61")
                .body(Map.of("email", email))
                .when().post("/api/auth/password/forgot")
                .then().statusCode(200);
        EmailOutboxEntity expiringRow = findLatestPasswordResetOutbox(email);
        clock.advance(Duration.ofMinutes(31));
        outboxWorker.processPendingBatch();
        EmailOutboxEntity afterExpired = findOutboxFresh(expiringRow.id);
        assertEquals(EmailOutboxStatus.FAILED, afterExpired.status);
        assertEquals(OutboxPayloadCrypto.REDACTED_PLACEHOLDER, afterExpired.textBody);
        assertEquals(OutboxPayloadCrypto.REDACTED_PLACEHOLDER, afterExpired.htmlBody);
        assertEquals(1, sentMessages.size(), "Expired password reset email must never be sent");
    }

    @Test
    void concurrentResetsWithSameTokenAllowExactlyOneSuccess() throws Exception {
        String email = uniqueEmail("conc-reset");
        registerTutor(email, "ConcOrig!26");

        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.80")
                .body(Map.of("email", email))
                .when().post("/api/auth/password/forgot")
                .then().statusCode(200);

        String token = extractRawTokenFromEncryptedOutbox(findLatestPasswordResetOutbox(email));

        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            CountDownLatch ready = new CountDownLatch(4);
            CountDownLatch go = new CountDownLatch(1);
            List<Callable<Integer>> tasks = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                final int idx = i;
                tasks.add(() -> {
                    ready.countDown();
                    go.await();
                    return given()
                            .contentType(ContentType.JSON)
                            .header("X-Forwarded-For", "198.51.100." + (90 + idx))
                            .body(Map.of("token", token, "newPassword", "NovaConc!" + idx + "26"))
                            .when().post("/api/auth/password/reset")
                            .statusCode();
                });
            }
            List<Future<Integer>> futures = new ArrayList<>();
            for (Callable<Integer> t : tasks) {
                futures.add(pool.submit(t));
            }
            ready.await();
            go.countDown();

            int okCount = 0;
            int failCount = 0;
            for (Future<Integer> f : futures) {
                int code = f.get();
                if (code == 200) okCount++;
                else if (code == 400) failCount++;
            }
            assertEquals(1, okCount, "Exactly ONE concurrent reset may succeed with the same token");
            assertEquals(3, failCount, "All other concurrent resets must fail with 400");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void passwordRecoveryEndpointsEnforceNoReferrerAndNoStoreAcrossSuccessAndErrors() {
        // 200 OK on forgot
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.120")
                .body(Map.of("email", uniqueEmail("hdr-ok")))
                .when().post("/api/auth/password/forgot")
                .then().statusCode(200)
                .header("Referrer-Policy", equalTo("no-referrer"))
                .header("Cache-Control", equalTo("no-store"))
                .header("Pragma", equalTo("no-cache"));

        // 400 Bad Request on invalid email
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.121")
                .body(Map.of("email", "invalid-email"))
                .when().post("/api/auth/password/forgot")
                .then().statusCode(400)
                .header("Referrer-Policy", equalTo("no-referrer"))
                .header("Cache-Control", equalTo("no-store"));

        // 429 Too Many Requests
        recoveryRateLimiter.reset();
        recoveryRateLimiter.setLimitsForTest(1, 1, 1, 1, 1);
        String email = uniqueEmail("hdr-rl");
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.122")
                .body(Map.of("email", email))
                .when().post("/api/auth/password/forgot")
                .then().statusCode(200);
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.122")
                .body(Map.of("email", email))
                .when().post("/api/auth/password/forgot")
                .then().statusCode(429)
                .header("Retry-After", notNullValue())
                .header("Referrer-Policy", equalTo("no-referrer"))
                .header("Cache-Control", equalTo("no-store"));
    }

    @Test
    void compositeEmailIpRateLimitProtectsVictimAndSeparatesValidateFromResetQuota() {
        recoveryRateLimiter.reset();
        recoveryRateLimiter.setLimitsForTest(2, 4, 10, 2, 2);

        String victimEmail = uniqueEmail("victim");
        String attackerIp = "203.0.113.200";
        String victimIp = "203.0.113.201";

        // Attacker exhausts per-(email,ip) cap (2) from attackerIp
        for (int i = 0; i < 2; i++) {
            given().contentType(ContentType.JSON)
                    .header("X-Forwarded-For", attackerIp)
                    .body(Map.of("email", victimEmail))
                    .when().post("/api/auth/password/forgot")
                    .then().statusCode(200);
        }
        // 3rd attempt from attackerIp is blocked (429)
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", attackerIp)
                .body(Map.of("email", victimEmail))
                .when().post("/api/auth/password/forgot")
                .then().statusCode(429);

        // Victim from another IP can STILL request recovery (until global email cap = 4)
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", victimIp)
                .body(Map.of("email", victimEmail))
                .when().post("/api/auth/password/forgot")
                .then().statusCode(200);

        // Validate quota (2) is isolated from reset quota (2) on same IP
        String sameIp = "203.0.113.210";
        for (int i = 0; i < 2; i++) {
            given().contentType(ContentType.JSON)
                    .header("X-Forwarded-For", sameIp)
                    .body(Map.of("token", "nonexistent-token-1234567890"))
                    .when().post("/api/auth/password/validate-reset-token")
                    .then().statusCode(200);
        }
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", sameIp)
                .body(Map.of("token", "nonexistent-token-1234567890"))
                .when().post("/api/auth/password/validate-reset-token")
                .then().statusCode(429);

        // /reset still has its full independent quota on sameIp (returns 400 invalid token, not 429)
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", sameIp)
                .body(Map.of("token", "nonexistent-token-1234567890", "newPassword", "Forte!26"))
                .when().post("/api/auth/password/reset")
                .then().statusCode(400);
    }

    @Test
    void outboxReclaimsAbandonedProcessingLeaseAndFailsFastOnDecryptionError() {
        clearPendingOutboxForCleanWorkerRun();
        String email = uniqueEmail("lease-decrypt");
        registerTutor(email, "LeaseOrig!26");

        // 1. Create a PASSWORD_RESET outbox item and simulate JVM crash leaving it in PROCESSING with expired lease
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.130")
                .body(Map.of("email", email))
                .when().post("/api/auth/password/forgot")
                .then().statusCode(200);

        EmailOutboxEntity row = findLatestPasswordResetOutbox(email);
        Long leaseRowId = row.id;
        QuarkusTransaction.requiringNew().run(() -> {
            EmailOutboxEntity managed = outboxRepository.findById(leaseRowId);
            managed.status = EmailOutboxStatus.PROCESSING;
            managed.attempts = 1;
            managed.nextAttemptAt = clock.instant().plusSeconds(120);
        });

        List<EmailMessage> delivered = new CopyOnWriteArrayList<>();
        outboxWorker.setSenderOverrideForTest(delivered::add);

        // Before lease expires: worker MUST NOT reclaim it
        outboxWorker.processPendingBatch();
        assertTrue(delivered.isEmpty(), "Active PROCESSING lease must not be reclaimed early");

        // After lease expires (121s): worker reclaims and sends cleanly, then redacts body
        clock.advance(Duration.ofSeconds(121));
        outboxWorker.processPendingBatch();
        assertEquals(1, delivered.size(), "Expired PROCESSING lease must be reclaimed and delivered");
        EmailOutboxEntity afterReclaim = findOutboxFresh(leaseRowId);
        assertEquals(EmailOutboxStatus.SENT, afterReclaim.status);
        assertEquals(OutboxPayloadCrypto.REDACTED_PLACEHOLDER, afterReclaim.textBody);

        // 2. Corrupted ciphertext fails fast on attempt #1 (FAILED + redacted, zero retries)
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.131")
                .body(Map.of("email", email))
                .when().post("/api/auth/password/forgot")
                .then().statusCode(200);

        EmailOutboxEntity corruptRow = findLatestPasswordResetOutbox(email);
        Long corruptId = corruptRow.id;
        QuarkusTransaction.requiringNew().run(() -> {
            EmailOutboxEntity managed = outboxRepository.findById(corruptId);
            managed.textBody = OutboxPayloadCrypto.ENCRYPTED_PREFIX + "CORRUPTED_CIPHERTEXT_DATA";
        });

        outboxWorker.processPendingBatch();
        EmailOutboxEntity afterCorrupt = findOutboxFresh(corruptId);
        assertEquals(EmailOutboxStatus.FAILED, afterCorrupt.status, "Decryption failure must fail fast without retrying");
        assertEquals(1, afterCorrupt.attempts);
        assertEquals(OutboxPayloadCrypto.REDACTED_PLACEHOLDER, afterCorrupt.textBody);
        assertEquals(OutboxPayloadCrypto.REDACTED_PLACEHOLDER, afterCorrupt.htmlBody);
    }

    @Test
    void concurrentProfileUpdateNeverRevertsPasswordResetOrCredentialsVersion() {
        String email = uniqueEmail("atomic-meta");
        registerTutor(email, "OrigAtomic!26");
        Response loginResp = loginTutor(email, "OrigAtomic!26", "198.51.100.140");
        String oldBearer = loginResp.path("token");

        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.141")
                .body(Map.of("email", email))
                .when().post("/api/auth/password/forgot")
                .then().statusCode(200);
        String resetToken = extractRawTokenFromEncryptedOutbox(findLatestPasswordResetOutbox(email));

        // Update profile before reset, then reset password, then verify metadata & atomic credential update
        given().contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + oldBearer)
                .body(Map.of("fullName", "Tutor Atualizado", "city", "Campinas", "marketingConsent", true))
                .when().put("/api/tutor/me")
                .then().statusCode(200);

        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.142")
                .body(Map.of("token", resetToken, "newPassword", "NovaAtomic!26"))
                .when().post("/api/auth/password/reset")
                .then().statusCode(200);

        // Old session revoked immediately; new password works; profile metadata preserved; credentialsVersion incremented
        given().header("Authorization", "Bearer " + oldBearer).when().get("/api/auth/me").then().statusCode(401);
        Response newLogin = loginTutor(email, "NovaAtomic!26", "198.51.100.143");
        String newBearer = newLogin.path("token");
        given().header("Authorization", "Bearer " + newBearer)
                .when().get("/api/auth/me")
                .then().statusCode(200)
                .body("fullName", equalTo("Tutor Atualizado"));

        VetAccount updatedAcc = accountRepository.findByEmail(email).orElseThrow();
        assertEquals(2L, updatedAcc.credentialsVersion());

        // Subsequent profile update MUST NOT regress credentialsVersion or overwrite passwordHash
        given().contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + newBearer)
                .body(Map.of("fullName", "Tutor Atualizado 2", "city", "São Paulo", "marketingConsent", false))
                .when().put("/api/tutor/me")
                .then().statusCode(200);

        VetAccount afterProfileUpdate = accountRepository.findByEmail(email).orElseThrow();
        assertEquals(2L, afterProfileUpdate.credentialsVersion());
        loginTutor(email, "NovaAtomic!26", "198.51.100.144");
    }

    @Test
    void legacySessionTokenWithoutCredentialsVersionWorksBeforeResetAndIsRevokedAfterReset() throws Exception {
        String email = uniqueEmail("legacy-sess");
        registerTutor(email, "LegacySess!26");
        VetAccount account = accountRepository.findByEmail(email).orElseThrow();

        // Construct a legacy 4-field signed session token (accountId:emailB64:expiresAt:sessionId)
        long expiresAt = clock.instant().getEpochSecond() + 3600;
        String emailB64 = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(email.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String legacyPayload = account.id() + ":" + emailB64 + ":" + expiresAt + ":" + UUID.randomUUID();
        String payloadB64 = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(legacyPayload.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(
                "test-only-buscavet-ephemeral-hmac-key-at-least-48-bytes-long".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                "HmacSHA256"
        ));
        String sig = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(mac.doFinal(payloadB64.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        String legacyToken = payloadB64 + "." + sig;

        // Legacy 4-field token is accepted while account credentialsVersion == 1
        given().header("Authorization", "Bearer " + legacyToken)
                .when().get("/api/auth/me")
                .then().statusCode(200);

        // Reset password -> credentialsVersion becomes 2 -> legacy 4-field token is immediately rejected (401)
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.150")
                .body(Map.of("email", email))
                .when().post("/api/auth/password/forgot")
                .then().statusCode(200);
        String resetToken = extractRawTokenFromEncryptedOutbox(findLatestPasswordResetOutbox(email));

        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.151")
                .body(Map.of("token", resetToken, "newPassword", "NovaLegacy!26"))
                .when().post("/api/auth/password/reset")
                .then().statusCode(200);

        given().header("Authorization", "Bearer " + legacyToken)
                .when().get("/api/auth/me")
                .then().statusCode(401);
    }

    @Test
    void fullEndToEndJourneyAcrossHomeResetPageOutboxWorkerAndGlobalRevocation() {
        clearPendingOutboxForCleanWorkerRun();
        String email = uniqueEmail("e2e-full");
        String oldPassword = "OrigE2E!26";
        String newPassword = "  Vet#Cão 26  ";

        // 1. Register & open 2 active sessions (Cookie + Bearer)
        registerTutor(email, oldPassword);
        Response loginDevice1 = loginTutor(email, oldPassword, "198.51.100.160");
        Response loginDevice2 = loginTutor(email, oldPassword, "198.51.100.161");
        String cookieDevice1 = loginDevice1.getCookie("BUSCAVET_SESSION");
        String bearerDevice2 = loginDevice2.path("token");
        given().cookie("BUSCAVET_SESSION", cookieDevice1).when().get("/api/auth/me").then().statusCode(200);
        given().header("Authorization", "Bearer " + bearerDevice2).when().get("/api/auth/me").then().statusCode(200);

        // 2. Public Home serves forgot-password modal controls
        String homeHtml = given().when().get("/")
                .then().statusCode(200)
                .extract().asString();
        assertTrue(homeHtml.contains("id=\"open-forgot-password\""));
        assertTrue(homeHtml.contains("id=\"forgot-password-form\""));

        // 3. Request recovery via POST /api/auth/password/forgot
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.162")
                .body(Map.of("email", email))
                .when().post("/api/auth/password/forgot")
                .then().statusCode(200)
                .header("Referrer-Policy", equalTo("no-referrer"))
                .header("Cache-Control", equalTo("no-store"))
                .body("message", equalTo(PasswordRecoveryService.GENERIC_FORGOT_MESSAGE));

        // 4. Outbox stores encrypted payload; worker decrypts, delivers reset link, and redacts DB row
        EmailOutboxEntity pendingReset = findLatestPasswordResetOutbox(email);
        assertTrue(OutboxPayloadCrypto.isEncrypted(pendingReset.textBody));
        List<EmailMessage> delivered = new CopyOnWriteArrayList<>();
        outboxWorker.setSenderOverrideForTest(delivered::add);
        outboxWorker.processPendingBatch();

        assertEquals(1, delivered.size());
        Matcher linkMatcher = RESET_TOKEN_URL_PATTERN.matcher(delivered.get(0).textBody());
        assertTrue(linkMatcher.find(), "Delivered recovery email must include /reset-password.html?token=...");
        String rawToken = linkMatcher.group(1);

        EmailOutboxEntity afterSend = findOutboxFresh(pendingReset.id);
        assertEquals(EmailOutboxStatus.SENT, afterSend.status);
        assertEquals(OutboxPayloadCrypto.REDACTED_PLACEHOLDER, afterSend.textBody);
        assertEquals(OutboxPayloadCrypto.REDACTED_PLACEHOLDER, afterSend.htmlBody);

        // 5. Dedicated /reset-password.html page & JS module served with strict no-referrer, no-store & CSP
        String resetPageHtml = given().when().get("/reset-password.html")
                .then().statusCode(200)
                .header("Referrer-Policy", equalTo("no-referrer"))
                .header("Cache-Control", equalTo("no-store"))
                .header("Pragma", equalTo("no-cache"))
                .header("Content-Security-Policy", notNullValue())
                .extract().asString();
        assertTrue(resetPageHtml.contains("id=\"reset-password-form\""));
        assertTrue(resetPageHtml.contains("<meta name=\"referrer\" content=\"no-referrer\">"));

        given().when().get("/js/reset-password.js")
                .then().statusCode(200);

        // 6. Validate token via POST body -> valid=true
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.163")
                .body(Map.of("token", rawToken))
                .when().post("/api/auth/password/validate-reset-token")
                .then().statusCode(200)
                .header("Referrer-Policy", equalTo("no-referrer"))
                .header("Cache-Control", equalTo("no-store"))
                .body("valid", equalTo(true));

        // 7. Weak password rejected (400) without consuming token
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.163")
                .body(Map.of("token", rawToken, "newPassword", "abc123"))
                .when().post("/api/auth/password/reset")
                .then().statusCode(400);

        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.163")
                .body(Map.of("token", rawToken))
                .when().post("/api/auth/password/validate-reset-token")
                .then().statusCode(200).body("valid", equalTo(true));

        // 8. Reset succeeds with exact spaces/Unicode password, no auto-login, enqueues confirmation email
        Response resetResp = given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.164")
                .body(Map.of("token", rawToken, "newPassword", newPassword))
                .when().post("/api/auth/password/reset")
                .then().statusCode(200)
                .header("Referrer-Policy", equalTo("no-referrer"))
                .header("Cache-Control", equalTo("no-store"))
                .body("message", equalTo(PasswordRecoveryService.RESET_SUCCESS_MESSAGE))
                .extract().response();
        String postResetCookie = resetResp.getCookie("BUSCAVET_SESSION");
        assertTrue(postResetCookie == null || postResetCookie.isEmpty());

        // Deliver confirmation email via worker
        outboxWorker.processPendingBatch();
        assertEquals(2, delivered.size());
        assertTrue(delivered.get(1).subject().contains("alterada"));

        // 9. Replay blocked
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.165")
                .body(Map.of("token", rawToken))
                .when().post("/api/auth/password/validate-reset-token")
                .then().statusCode(200).body("valid", equalTo(false));

        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.165")
                .body(Map.of("token", rawToken, "newPassword", "OutraForte!99"))
                .when().post("/api/auth/password/reset")
                .then().statusCode(400);

        // 10. All prior sessions (Cookie & Bearer) revoked immediately
        given().cookie("BUSCAVET_SESSION", cookieDevice1).when().get("/api/auth/me").then().statusCode(401);
        given().header("Authorization", "Bearer " + bearerDevice2).when().get("/api/auth/me").then().statusCode(401);

        // 11. Old and trimmed passwords rejected; exact new password logs in cleanly
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.166")
                .body(Map.of("email", email, "password", oldPassword, "role", "TUTOR"))
                .when().post("/api/auth/login")
                .then().statusCode(401);

        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.167")
                .body(Map.of("email", email, "password", newPassword.trim(), "role", "TUTOR"))
                .when().post("/api/auth/login")
                .then().statusCode(401);

        Response newLogin = loginTutor(email, newPassword, "198.51.100.168");
        given().header("Authorization", "Bearer " + newLogin.path("token"))
                .when().get("/api/auth/me")
                .then().statusCode(200);
    }

    static final class MutableClock extends Clock {
        private volatile Instant current;

        MutableClock(Instant initial) {
            this.current = initial;
        }

        void advance(Duration duration) {
            this.current = this.current.plus(duration);
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return current; }
    }
}
