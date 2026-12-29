package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.exception.RateLimitExceededException;
import br.com.buscavet.application.service.ServiceRequestLifecycleService;
import br.com.buscavet.application.service.SessionAuthenticationService;
import br.com.buscavet.application.service.VeterinaryEstablishmentService;
import br.com.buscavet.infrastructure.security.ClientIpResolver;
import br.com.buscavet.infrastructure.security.InMemoryLoginRateLimiter;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import jakarta.ws.rs.ClientErrorException;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 1 Security Remediation regression suite covering:
 * - BV-AUD-003: Legacy status-update state machine & financial closing bypass
 * - BV-AUD-004: Legacy public service-request creation authentication, validation, duplicate & rate limiting
 * - BV-AUD-005: Administrative establishments reload protection, concurrency & cooldown (without real CSV load)
 * - BV-AUD-006: X-Forwarded-For spoofing prevention & bounded rate limiter memory
 */
@QuarkusTest
class Phase1SecurityRemediationTest {

    @Inject
    ServiceRequestLifecycleService lifecycleService;

    @Inject
    InMemoryLoginRateLimiter loginRateLimiter;

    @Inject
    SessionAuthenticationService sessionAuthenticationService;

    private MutableClock testClock;

    @BeforeEach
    void resetLimiters() {
        lifecycleService.resetCreationRateLimit();
        testClock = new MutableClock(Instant.parse("2026-12-28T15:00:00Z"));
        loginRateLimiter.setClock(testClock);
        loginRateLimiter.reset();
    }

    @AfterEach
    void restoreLimiters() {
        lifecycleService.resetCreationRateLimit();
        loginRateLimiter.setClock(Clock.systemUTC());
        loginRateLimiter.reset();
    }

    private String registerAndGetCookie(String fullName, String role) {
        String email = role.toLowerCase() + "-" + UUID.randomUUID().toString().substring(0, 8) + "@sec.buscavet.test";
        return given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "fullName", fullName,
                        "email", email,
                        "password", "StrongPass!2026",
                        "role", role,
                        "privacyNoticeAccepted", true
                ))
                .when()
                .post("/api/auth/register")
                .then()
                .statusCode(200)
                .extract()
                .cookie("BUSCAVET_SESSION");
    }

    private long createVetProfile(String vetCookie, String name) {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        return ((Number) given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.ofEntries(
                        Map.entry("nome", name),
                        Map.entry("crmv", "CRMV-SP SEC-" + suffix),
                        Map.entry("email", "vet-" + suffix + "@sec.buscavet.test"),
                        Map.entry("telefone", "(11) 99999-1111"),
                        Map.entry("cidade", "São Paulo"),
                        Map.entry("especialidades", List.of("Clínica Geral", "Vacinação")),
                        Map.entry("acceptsInsurance", false),
                        Map.entry("insurances", List.of()),
                        Map.entry("homeService", true),
                        Map.entry("clinicPrice", new BigDecimal("180.00")),
                        Map.entry("homeVisitPrice", new BigDecimal("260.00")),
                        Map.entry("open24Hours", true),
                        Map.entry("weeklySchedule", List.of()),
                        Map.entry("latitude", -23.5505),
                        Map.entry("longitude", -46.6333)
                ))
                .when()
                .put("/api/vet-portal/me/profile")
                .then()
                .statusCode(200)
                .extract()
                .path("id")).longValue();
    }

    // =========================================================================
    // BV-AUD-003: Legacy PATCH /api/vet-portal/me/service-requests/{id}/status
    // =========================================================================
    @Test
    void legacyStatusEndpointEnforcesStateMachineFinancialClosingAndOwnership() {
        String vetACookie = registerAndGetCookie("Dra. Sec Vet A", "VETERINARIAN");
        String vetBCookie = registerAndGetCookie("Dr. Sec Vet B", "VETERINARIAN");
        String tutorCookie = registerAndGetCookie("Tutor Sec A", "TUTOR");

        long vetAProfileId = createVetProfile(vetACookie, "Dra. Sec Vet A");
        createVetProfile(vetBCookie, "Dr. Sec Vet B");

        long reqId = ((Number) given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "vetProfileId", vetAProfileId,
                        "petName", "Bidu",
                        "petSpecies", "DOG",
                        "specialty", "Clínica Geral",
                        "modality", "CLINIC",
                        "urgency", "IMMEDIATE",
                        "reason", "Avaliação clínica anual"
                ))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(201)
                .body("request.status", equalTo("PENDING"))
                .body("request.originalPrice", equalTo(180.0f))
                .extract()
                .path("request.id")).longValue();

        // Anonymous and Tutor cannot invoke legacy vet status endpoint
        given().contentType(ContentType.JSON).body(Map.of("status", "ACCEPTED"))
                .when().patch("/api/vet-portal/me/service-requests/{id}/status", reqId)
                .then().statusCode(401);
        given().cookie("BUSCAVET_SESSION", tutorCookie).contentType(ContentType.JSON).body(Map.of("status", "ACCEPTED"))
                .when().patch("/api/vet-portal/me/service-requests/{id}/status", reqId)
                .then().statusCode(403);

        // Non-owner Vet B cannot mutate Vet A's request
        given().cookie("BUSCAVET_SESSION", vetBCookie).contentType(ContentType.JSON).body(Map.of("status", "ACCEPTED"))
                .when().patch("/api/vet-portal/me/service-requests/{id}/status", reqId)
                .then().statusCode(403);

        // Missing or blank status must return 400 (never silently default to PENDING)
        given().cookie("BUSCAVET_SESSION", vetACookie).contentType(ContentType.JSON).body(Map.of())
                .when().patch("/api/vet-portal/me/service-requests/{id}/status", reqId)
                .then().statusCode(400);
        given().cookie("BUSCAVET_SESSION", vetACookie).contentType(ContentType.JSON).body(Map.of("status", "   "))
                .when().patch("/api/vet-portal/me/service-requests/{id}/status", reqId)
                .then().statusCode(400);

        // Cannot skip states directly: PENDING -> COMPLETED and PENDING -> IN_PROGRESS must be blocked (409)
        given().cookie("BUSCAVET_SESSION", vetACookie).contentType(ContentType.JSON).body(Map.of("status", "COMPLETED"))
                .when().patch("/api/vet-portal/me/service-requests/{id}/status", reqId)
                .then().statusCode(409);
        given().cookie("BUSCAVET_SESSION", vetACookie).contentType(ContentType.JSON).body(Map.of("status", "IN_PROGRESS"))
                .when().patch("/api/vet-portal/me/service-requests/{id}/status", reqId)
                .then().statusCode(409);

        // Confirm status remained PENDING in DB
        given().cookie("BUSCAVET_SESSION", vetACookie)
                .when().get("/api/service-requests/{id}", reqId)
                .then().statusCode(200)
                .body("request.status", equalTo("PENDING"));

        // Valid transitions via legacy route: PENDING -> ACCEPTED -> IN_PROGRESS
        given().cookie("BUSCAVET_SESSION", vetACookie).contentType(ContentType.JSON).body(Map.of("status", "ACCEPTED"))
                .when().patch("/api/vet-portal/me/service-requests/{id}/status", reqId)
                .then().statusCode(200)
                .body("status", equalTo("ACCEPTED"));
        given().cookie("BUSCAVET_SESSION", vetACookie).contentType(ContentType.JSON).body(Map.of("status", "IN_PROGRESS"))
                .when().patch("/api/vet-portal/me/service-requests/{id}/status", reqId)
                .then().statusCode(200)
                .body("status", equalTo("IN_PROGRESS"));

        // Vet requests a price adjustment (+R$ 75.00), now PENDING tutor decision
        long adjustmentId = ((Number) given()
                .cookie("BUSCAVET_SESSION", vetACookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "amount", new BigDecimal("75.00"),
                        "description", "Exame complementar rápido de glicemia",
                        "justification", "Alteração clínica identificada durante consulta presencial"
                ))
                .when()
                .post("/api/service-requests/{id}/price-adjustments", reqId)
                .then()
                .statusCode(201)
                .extract()
                .path("id")).longValue();

        // Legacy route MUST block COMPLETED while price adjustment is PENDING (409)
        given().cookie("BUSCAVET_SESSION", vetACookie).contentType(ContentType.JSON).body(Map.of("status", "COMPLETED"))
                .when().patch("/api/vet-portal/me/service-requests/{id}/status", reqId)
                .then().statusCode(409);

        // Confirm status is still IN_PROGRESS and finalPrice is still null
        given().cookie("BUSCAVET_SESSION", vetACookie)
                .when().get("/api/service-requests/{id}", reqId)
                .then().statusCode(200)
                .body("request.status", equalTo("IN_PROGRESS"))
                .body("request.finalPrice", nullValue());

        // Tutor approves the adjustment
        given().cookie("BUSCAVET_SESSION", tutorCookie)
                .when().patch("/api/service-requests/{id}/price-adjustments/{adjId}/approve", reqId, adjustmentId)
                .then().statusCode(200)
                .body("status", equalTo("APPROVED"));

        // Now legacy route COMPLETED succeeds and closes finalPrice = 180 + 75 = 255.00
        given().cookie("BUSCAVET_SESSION", vetACookie).contentType(ContentType.JSON).body(Map.of("status", "COMPLETED"))
                .when().patch("/api/vet-portal/me/service-requests/{id}/status", reqId)
                .then().statusCode(200)
                .body("status", equalTo("COMPLETED"));

        given().cookie("BUSCAVET_SESSION", vetACookie)
                .when().get("/api/service-requests/{id}", reqId)
                .then().statusCode(200)
                .body("request.status", equalTo("COMPLETED"))
                .body("request.originalPrice", equalTo(180.0f))
                .body("request.finalPrice", equalTo(255.0f))
                .body("events.size()", greaterThanOrEqualTo(4));

        // Cannot reopen COMPLETED back to IN_PROGRESS or PENDING (409) and finalPrice remains immutable
        given().cookie("BUSCAVET_SESSION", vetACookie).contentType(ContentType.JSON).body(Map.of("status", "IN_PROGRESS"))
                .when().patch("/api/vet-portal/me/service-requests/{id}/status", reqId)
                .then().statusCode(409);
        given().cookie("BUSCAVET_SESSION", vetACookie).contentType(ContentType.JSON).body(Map.of("status", "PENDING"))
                .when().patch("/api/vet-portal/me/service-requests/{id}/status", reqId)
                .then().statusCode(409);

        given().cookie("BUSCAVET_SESSION", vetACookie)
                .when().get("/api/service-requests/{id}", reqId)
                .then().statusCode(200)
                .body("request.status", equalTo("COMPLETED"))
                .body("request.finalPrice", equalTo(255.0f));
    }

    // =========================================================================
    // BV-AUD-004: Legacy public service-request creation + duplicate & rate limit
    // =========================================================================
    @Test
    void legacyPublicServiceRequestRouteRequiresTutorAndEnforcesValidationDuplicateAndRateLimit() {
        String vetCookie = registerAndGetCookie("Dr. Public Req Vet", "VETERINARIAN");
        String tutorACookie = registerAndGetCookie("Tutor Real A", "TUTOR");
        String tutorBCookie = registerAndGetCookie("Tutor Real B", "TUTOR");
        long vetProfileId = createVetProfile(vetCookie, "Dr. Public Req Vet");

        Map<String, Object> legacyPayload = Map.of(
                "tutorName", "Nome Forjado Pelo Cliente",
                "petName", "Luna",
                "petSpecies", "CAT",
                "serviceType", "Clínica Geral",
                "notes", "Check-up preventivo"
        );

        // Anonymous request blocked (401)
        given().contentType(ContentType.JSON).body(legacyPayload)
                .when().post("/api/vet-portal/public/profiles/{id}/service-requests", vetProfileId)
                .then().statusCode(401);

        // Veterinarian-only account blocked (403)
        given().cookie("BUSCAVET_SESSION", vetCookie).contentType(ContentType.JSON).body(legacyPayload)
                .when().post("/api/vet-portal/public/profiles/{id}/service-requests", vetProfileId)
                .then().statusCode(403);

        // Authenticated tutor succeeds (201) and server derives tutorName from session (not payload!)
        long createdId = ((Number) given()
                .cookie("BUSCAVET_SESSION", tutorACookie)
                .contentType(ContentType.JSON)
                .body(legacyPayload)
                .when()
                .post("/api/vet-portal/public/profiles/{id}/service-requests", vetProfileId)
                .then()
                .statusCode(201)
                .body("tutorName", equalTo("Tutor Real A"))
                .body("petName", equalTo("Luna"))
                .body("status", equalTo("PENDING"))
                .extract()
                .path("id")).longValue();

        // Confirm it went through full lifecycle (has contracted originalPrice & creation event)
        given().cookie("BUSCAVET_SESSION", tutorACookie)
                .when().get("/api/service-requests/{id}", createdId)
                .then().statusCode(200)
                .body("request.originalPrice", equalTo(180.0f))
                .body("events.size()", greaterThanOrEqualTo(1));

        // Duplicate identical submission within window rejected with 409
        given().cookie("BUSCAVET_SESSION", tutorACookie).contentType(ContentType.JSON).body(legacyPayload)
                .when().post("/api/vet-portal/public/profiles/{id}/service-requests", vetProfileId)
                .then().statusCode(409);

        // Nonexistent vet profile returns 404
        given().cookie("BUSCAVET_SESSION", tutorACookie).contentType(ContentType.JSON).body(legacyPayload)
                .when().post("/api/vet-portal/public/profiles/{id}/service-requests", 999999L)
                .then().statusCode(404);

        // Pet owned by Tutor B cannot be used by Tutor A on /api/service-requests (403)
        long tutorBPetId = ((Number) given()
                .cookie("BUSCAVET_SESSION", tutorBCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("name", "Thor B", "species", "DOG", "size", "MEDIUM"))
                .when().post("/api/tutor/me/pets")
                .then().statusCode(201)
                .extract().path("id")).longValue();

        given().cookie("BUSCAVET_SESSION", tutorACookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "vetProfileId", vetProfileId,
                        "petId", tutorBPetId,
                        "specialty", "Clínica Geral",
                        "modality", "CLINIC",
                        "urgency", "IMMEDIATE",
                        "reason", "Tentativa com pet de outro tutor"
                ))
                .when().post("/api/service-requests")
                .then().statusCode(403);

        // Rate limit burst from Tutor B hits 429 + Retry-After
        lifecycleService.resetCreationRateLimit();
        int rateLimitedCount = 0;
        for (int i = 1; i <= 18; i++) {
            int status = given()
                    .cookie("BUSCAVET_SESSION", tutorBCookie)
                    .contentType(ContentType.JSON)
                    .body(Map.of(
                            "vetProfileId", vetProfileId,
                            "petName", "PetBurst-" + i,
                            "petSpecies", "DOG",
                            "specialty", "Clínica Geral",
                            "modality", "CLINIC",
                            "urgency", "IMMEDIATE",
                            "reason", "Motivo distinto #" + i
                    ))
                    .when()
                    .post("/api/service-requests")
                    .statusCode();
            if (status == 429) {
                rateLimitedCount++;
            } else {
                assertEquals(201, status, "Requisições dentro da cota devem retornar 201");
            }
        }
        assertTrue(rateLimitedCount >= 1, "Excesso de criação de chamados deve retornar 429");
    }

    // =========================================================================
    // BV-AUD-005: POST /api/establishments/reload protection + cooldown/lock
    // =========================================================================
    @Test
    void reloadEndpointBlocksPublicTutorVetAndInvalidAdminTokenWhileKeepingPublicGetWorking() {
        String tutorCookie = registerAndGetCookie("Tutor Reload", "TUTOR");
        String vetCookie = registerAndGetCookie("Vet Reload", "VETERINARIAN");

        // Anonymous blocked with 401
        given().when().post("/api/establishments/reload").then().statusCode(401);

        // Regular TUTOR and VETERINARIAN accounts do NOT have admin privileges (403)
        given().cookie("BUSCAVET_SESSION", tutorCookie)
                .when().post("/api/establishments/reload").then().statusCode(403);
        given().cookie("BUSCAVET_SESSION", vetCookie)
                .when().post("/api/establishments/reload").then().statusCode(403);

        // Invalid X-Admin-Token blocked with 403
        given().header("X-Admin-Token", "invalid-token-attempt-12345678901234567890")
                .when().post("/api/establishments/reload").then().statusCode(403);

        // Public GET endpoints remain completely functional
        given().when().get("/api/establishments/status").then().statusCode(200);
        given().queryParam("lat", -23.5505).queryParam("lng", -46.6333).queryParam("radiusKm", 5)
                .when().get("/api/establishments/nearby").then().statusCode(200);
    }

    @Test
    void reloadEndpointEnforcesEnableFlagAdminTokenCooldownAndConcurrencyWithoutLoadingRealCsv() throws Exception {
        byte[] randomBytes = new byte[36];
        new SecureRandom().nextBytes(randomBytes);
        String validAdminToken = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
        AtomicInteger reloadInvocations = new AtomicInteger(0);
        CountDownLatch insideReload = new CountDownLatch(1);
        CountDownLatch releaseReload = new CountDownLatch(1);

        VeterinaryEstablishmentService stubService = new VeterinaryEstablishmentService(null, null, null, false, 0) {
            @Override
            public DatasetStatus reloadDataset() {
                reloadInvocations.incrementAndGet();
                insideReload.countDown();
                try {
                    releaseReload.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                return new DatasetStatus("stub", 0L, Map.of());
            }
        };

        // Disabled by default -> even valid token must fail with 403
        VeterinaryEstablishmentResource disabledResource = new VeterinaryEstablishmentResource(
                stubService, sessionAuthenticationService, false, Optional.of(validAdminToken), 60L);
        assertThrows(ForbiddenException.class, () -> disabledResource.reload(validAdminToken, null, null));
        assertEquals(0, reloadInvocations.get());

        // Enabled -> missing auth throws 401
        VeterinaryEstablishmentResource enabledResource = new VeterinaryEstablishmentResource(
                stubService, sessionAuthenticationService, true, Optional.of(validAdminToken), 60L);
        assertThrows(NotAuthorizedException.class, () -> enabledResource.reload(null, null, null));
        assertThrows(ForbiddenException.class, () -> enabledResource.reload("wrong-token", null, null));

        // Authorized concurrent execution -> second call must receive 409 Conflict
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<VeterinaryEstablishmentService.DatasetStatus> firstCall = pool.submit(
                    () -> enabledResource.reload(validAdminToken, null, null));
            assertTrue(insideReload.await(3, TimeUnit.SECONDS), "Primeira recarga deveria ter iniciado");

            ClientErrorException conflict = assertThrows(
                    ClientErrorException.class,
                    () -> enabledResource.reload(validAdminToken, null, null));
            assertEquals(409, conflict.getResponse().getStatus());

            releaseReload.countDown();
            VeterinaryEstablishmentService.DatasetStatus ok = firstCall.get(5, TimeUnit.SECONDS);
            assertEquals("stub", ok.storageMode());
            assertEquals(1, reloadInvocations.get());
        } finally {
            pool.shutdownNow();
        }

        // Immediate repeat after completion hits cooldown (429)
        RateLimitExceededException cooldownEx = assertThrows(
                RateLimitExceededException.class,
                () -> enabledResource.reload(validAdminToken, null, null));
        assertTrue(cooldownEx.getRetryAfterSeconds() > 0);
        assertEquals(1, reloadInvocations.get());
    }

    // =========================================================================
    // BV-AUD-006: X-Forwarded-For spoofing resistance & bounded limiter memory
    // =========================================================================
    @Test
    void clientIpResolverIgnoresUntrustedHeadersAndExtractsRightmostUntrustedHop() {
        ClientIpResolver resolver = new ClientIpResolver("127.0.0.1,::1,10.0.0.0/8,172.16.0.0/12");

        // Direct connection from untrusted internet client -> forged X-Forwarded-For MUST be ignored!
        assertEquals("198.51.100.5", resolver.resolve("198.51.100.5", "1.2.3.4"));
        assertEquals("198.51.100.5", resolver.resolve("198.51.100.5", "1.2.3.4, 5.6.7.8"));

        // Behind trusted proxy (e.g. Render LB in 10.0.0.0/8) -> attacker prepends fake IP on left
        assertEquals("203.0.113.77", resolver.resolve("10.0.1.25", "1.1.1.1, 203.0.113.77"));

        // Multi-hop trusted proxies -> skips internal proxy on right and returns real client IP
        assertEquals("203.0.113.88", resolver.resolve("127.0.0.1", "9.9.9.9, 203.0.113.88, 10.20.30.40"));

        // Malformed rightmost hop fails safe to socket peer IP
        assertEquals("10.0.1.25", resolver.resolve("10.0.1.25", "203.0.113.77, not-an-ip.evil"));
    }

    @Test
    void attackerCannotBypassLoginRateLimitByPrependingFakeXForwardedForIps() {
        String email = "xff-spoof-" + UUID.randomUUID().toString().substring(0, 8) + "@sec.buscavet.test";
        String password = "RealPassword!2026";
        given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "fullName", "Tutor XFF",
                        "email", email,
                        "password", password,
                        "role", "TUTOR",
                        "privacyNoticeAccepted", true
                ))
                .when()
                .post("/api/auth/register")
                .then()
                .statusCode(200);

        String realClientIpAddedByProxy = "198.51.100.77";

        // Attacker rotates spoofed leftmost IP on every attempt; proxy always appends real client IP on the right
        for (int i = 1; i <= 5; i++) {
            given()
                    .contentType(ContentType.JSON)
                    .header("X-Forwarded-For", "192.0.2." + i + ", " + realClientIpAddedByProxy)
                    .body(Map.of("email", email, "password", "WrongPass!" + i, "role", "TUTOR"))
                    .when()
                    .post("/api/auth/login")
                    .then()
                    .statusCode(401);
        }

        // 6th attempt with yet another spoofed leftmost IP MUST still be blocked with 429 + Retry-After!
        given()
                .contentType(ContentType.JSON)
                .header("X-Forwarded-For", "192.0.2.99, " + realClientIpAddedByProxy)
                .body(Map.of("email", email, "password", password, "role", "TUTOR"))
                .when()
                .post("/api/auth/login")
                .then()
                .statusCode(429)
                .header("Retry-After", notNullValue());
    }

    @Test
    void loginRateLimiterBoundsMemoryAndEvictsExpiredBuckets() {
        InMemoryLoginRateLimiter bounded = new InMemoryLoginRateLimiter(5, 60, 60, 25, 50);
        MutableClock clock = new MutableClock(Instant.parse("2026-12-28T16:00:00Z"));
        bounded.setClock(clock);

        // Flood 400 unique email+IP combinations
        for (int i = 0; i < 400; i++) {
            bounded.recordFailure("flood-" + i + "@example.com", "203.0.113." + (i % 250));
        }

        assertTrue(bounded.estimatedAccountBucketCount() <= 50,
                "Account buckets devem respeitar o teto de memória (50), atual=" + bounded.estimatedAccountBucketCount());
        assertTrue(bounded.estimatedIpBucketCount() <= 50,
                "IP buckets devem respeitar o teto de memória (50), atual=" + bounded.estimatedIpBucketCount());

        // Advance past windowSeconds + lockoutSeconds -> Caffeine evicts stale buckets
        clock.advance(Duration.ofSeconds(130));
        assertEquals(0, bounded.estimatedAccountBucketCount(), "Buckets expirados devem ser limpos");
        assertEquals(0, bounded.estimatedIpBucketCount(), "IP buckets expirados devem ser limpos");
    }

    private static final class MutableClock extends Clock {
        private volatile Instant current;

        MutableClock(Instant initial) {
            this.current = initial;
        }

        void advance(Duration duration) {
            this.current = this.current.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
