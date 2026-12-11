package br.com.buscavet.security;

import br.com.buscavet.domain.repository.RateLimiter;
import br.com.buscavet.interfaces.rest.AuthResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.notNullValue;

@QuarkusTest
@TestProfile(AdminReloadAndRateLimitSecurityTest.StrictLimitsProfile.class)
class AdminReloadAndRateLimitSecurityTest {

    public static class StrictLimitsProfile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of(
                    "buscavet.establishments.reload-cooldown-seconds", "30",
                    "buscavet.ratelimit.auth-per-minute", "3",
                    "buscavet.ratelimit.admin-reload-per-minute", "10",
                    "buscavet.admin.api-token", "test-only-admin-api-token-with-sufficient-length-12345"
            );
        }
    }

    @Inject
    RateLimiter rateLimiter;

    @BeforeEach
    void resetRateLimits() {
        rateLimiter.resetAll();
    }

    @Test
    void protectsEstablishmentsReloadForAdminOnlyAndEnforcesCooldown() {
        // 1. Anônimo -> 401
        given()
                .when().post("/api/establishments/reload")
                .then()
                .statusCode(401);

        // 2. Veterinário autenticado (role VET, não ADMIN) -> 403
        String email = "regular-vet+" + UUID.randomUUID().toString().substring(0, 8) + "@buscavet.test";
        Response reg = given()
                .contentType("application/json")
                .body("""
                        {
                          "fullName": "Vet Comum",
                          "email": "%s",
                          "password": "StrongTestPassword#2026"
                        }
                        """.formatted(email))
                .when().post("/api/auth/register")
                .then()
                .statusCode(201)
                .extract().response();

        given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, reg.getCookie(AuthResource.SESSION_COOKIE_NAME))
                .cookie(AuthResource.CSRF_COOKIE_NAME, reg.getCookie(AuthResource.CSRF_COOKIE_NAME))
                .header("X-CSRF-Token", reg.getCookie(AuthResource.CSRF_COOKIE_NAME))
                .when().post("/api/establishments/reload")
                .then()
                .statusCode(403);

        // 3. Token administrativo inválido -> 401
        given()
                .header("X-Admin-Token", "wrong-token")
                .when().post("/api/establishments/reload")
                .then()
                .statusCode(401);

        // 4. Token administrativo válido -> 200 OK
        given()
                .header("X-Admin-Token", "test-only-admin-api-token-with-sufficient-length-12345")
                .when().post("/api/establishments/reload")
                .then()
                .statusCode(200)
                .body("storageMode", notNullValue());

        // 5. Segunda chamada imediata dentro do cooldown -> 429 Too Many Requests + Retry-After
        given()
                .header("X-Admin-Token", "test-only-admin-api-token-with-sufficient-length-12345")
                .when().post("/api/establishments/reload")
                .then()
                .statusCode(429)
                .header("Retry-After", notNullValue());
    }

    @Test
    void rateLimitsExcessiveLoginAttemptsWith429AndRetryAfter() {
        String payload = """
                {
                  "email": "bruteforce@buscavet.test",
                  "password": "WrongPassword!2026"
                }
                """;

        // 3 primeiras tentativas dentro do limite (3/min) respondem 401
        for (int i = 0; i < 3; i++) {
            given()
                    .contentType("application/json")
                    .body(payload)
                    .when().post("/api/auth/login")
                    .then()
                    .statusCode(401);
        }

        // 4ª tentativa excede o limite -> 429 Too Many Requests + Retry-After
        given()
                .contentType("application/json")
                .body(payload)
                .when().post("/api/auth/login")
                .then()
                .statusCode(429)
                .header("Retry-After", notNullValue());
    }
}
