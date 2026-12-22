package br.com.buscavet.interfaces.rest;

import br.com.buscavet.infrastructure.security.InMemoryLoginRateLimiter;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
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
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@QuarkusTest
class LoginRateLimitingSecurityTest {

    @Inject
    InMemoryLoginRateLimiter rateLimiter;

    private MutableClock controllableClock;

    @BeforeEach
    void setupClock() {
        controllableClock = new MutableClock(Instant.parse("2026-12-21T18:00:00Z"));
        rateLimiter.setClock(controllableClock);
        rateLimiter.reset();
    }

    @AfterEach
    void restoreClock() {
        rateLimiter.setClock(Clock.systemUTC());
        rateLimiter.reset();
    }

    private String registerTutor(String email, String password) {
        return given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "fullName", "Tutor RateLimit",
                        "email", email,
                        "password", password,
                        "role", "TUTOR",
                        "privacyNoticeAccepted", true
                ))
                .when()
                .post("/api/auth/register")
                .then()
                .statusCode(200)
                .extract()
                .path("token");
    }

    @Test
    void enforcesLockoutAfterFiveFailuresWithRetryAfterAndReleasesAfterWindowExpires() {
        String email = "rl-user-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        String password = "ValidPassword!123";
        registerTutor(email, password);

        // Login correto inicialmente funciona
        given()
                .contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.10")
                .body(Map.of("email", email, "password", password, "role", "TUTOR"))
                .when()
                .post("/api/auth/login")
                .then()
                .statusCode(200);

        // 5 tentativas malsucedidas retornam 401
        for (int i = 0; i < 5; i++) {
            given()
                    .contentType(ContentType.JSON)
                    .header("X-Forwarded-For", "198.51.100.10")
                    .body(Map.of("email", email, "password", "WrongPass!" + i, "role", "TUTOR"))
                    .when()
                    .post("/api/auth/login")
                    .then()
                    .statusCode(401)
                    .body("message", equalTo("E-mail ou senha inválidos."));
        }

        // 6ª tentativa (mesmo com senha correta!) é bloqueada com 429 + Retry-After
        String retryAfter = given()
                .contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.10")
                .body(Map.of("email", email, "password", password, "role", "TUTOR"))
                .when()
                .post("/api/auth/login")
                .then()
                .statusCode(429)
                .header("Retry-After", notNullValue())
                .extract()
                .header("Retry-After");
        assertTrue(Long.parseLong(retryAfter) > 0, "Retry-After deve ser positivo");

        // Outro IP legítimo NÃO fica bloqueado por ataque de terceiros (proteção anti-DoS)
        given()
                .contentType(ContentType.JSON)
                .header("X-Forwarded-For", "203.0.113.55")
                .body(Map.of("email", email, "password", password, "role", "TUTOR"))
                .when()
                .post("/api/auth/login")
                .then()
                .statusCode(200);

        // Avança o relógio 15 minutos + 1 segundo -> bloqueio expira automaticamente
        controllableClock.advance(Duration.ofSeconds(901));

        given()
                .contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.10")
                .body(Map.of("email", email, "password", password, "role", "TUTOR"))
                .when()
                .post("/api/auth/login")
                .then()
                .statusCode(200);
    }

    @Test
    void isolatesDifferentAccountsAndPreventsUserEnumeration() {
        String existingEmail = "rl-exists-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        String otherEmail = "rl-other-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        String nonExistentEmail = "rl-ghost-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        registerTutor(existingEmail, "SecretPass!1");
        registerTutor(otherEmail, "SecretPass!2");

        // Bloqueia existingEmail no IP 198.51.100.20
        for (int i = 0; i < 5; i++) {
            given().contentType(ContentType.JSON)
                    .header("X-Forwarded-For", "198.51.100.20")
                    .body(Map.of("email", existingEmail, "password", "BadPass!" + i, "role", "TUTOR"))
                    .when().post("/api/auth/login")
                    .then().statusCode(401);
        }
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.20")
                .body(Map.of("email", existingEmail, "password", "SecretPass!1", "role", "TUTOR"))
                .when().post("/api/auth/login")
                .then().statusCode(429);

        // Outra conta no mesmo IP continua conseguindo fazer login normalmente
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.20")
                .body(Map.of("email", otherEmail, "password", "SecretPass!2", "role", "TUTOR"))
                .when().post("/api/auth/login")
                .then().statusCode(200);

        // Conta inexistente sofre exatamente o mesmo comportamento (5x 401 idêntico -> 429) sem vazar existência
        for (int i = 0; i < 5; i++) {
            given().contentType(ContentType.JSON)
                    .header("X-Forwarded-For", "198.51.100.30")
                    .body(Map.of("email", nonExistentEmail, "password", "AnyPass!" + i, "role", "TUTOR"))
                    .when().post("/api/auth/login")
                    .then().statusCode(401)
                    .body("message", equalTo("E-mail ou senha inválidos."));
        }
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.30")
                .body(Map.of("email", nonExistentEmail, "password", "AnyPass!9", "role", "TUTOR"))
                .when().post("/api/auth/login")
                .then().statusCode(429)
                .header("Retry-After", notNullValue());
    }

    @Test
    void enforcesRateLimitUnderConcurrentLoginAttempts() throws Exception {
        String email = "rl-conc-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        registerTutor(email, "RealSecret!9");

        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Integer>> tasks = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                final int idx = i;
                tasks.add(() -> given()
                        .contentType(ContentType.JSON)
                        .header("X-Forwarded-For", "198.51.100.99")
                        .body(Map.of("email", email, "password", "Wrong!" + idx, "role", "TUTOR"))
                        .when()
                        .post("/api/auth/login")
                        .statusCode());
            }
            List<Future<Integer>> futures = pool.invokeAll(tasks);
            long count401 = 0;
            long count429 = 0;
            for (Future<Integer> f : futures) {
                int code = f.get();
                assertTrue(code == 401 || code == 429, "Esperado 401 ou 429, obtido " + code);
                if (code == 401) count401++;
                if (code == 429) count429++;
            }
            assertTrue(count429 >= 1, "Tentativas simultâneas acima do limite devem gerar 429");
            assertEquals(10, count401 + count429);
        } finally {
            pool.shutdownNow();
        }
    }

    static final class MutableClock extends Clock {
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
