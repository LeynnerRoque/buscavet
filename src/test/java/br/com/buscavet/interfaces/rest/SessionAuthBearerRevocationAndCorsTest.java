package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.service.SessionTokenService;
import br.com.buscavet.domain.model.VerifiedSession;
import br.com.buscavet.domain.repository.RevokedSessionRepository;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@QuarkusTest
class SessionAuthBearerRevocationAndCorsTest {

    @Inject
    SessionTokenService tokenService;

    @Inject
    RevokedSessionRepository revokedSessionRepository;

    @AfterEach
    void restoreClock() {
        tokenService.setClock(Clock.systemUTC());
    }

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    }

    private String register(String email, String password, String role) {
        Map<String, Object> body = "TUTOR".equals(role)
                ? Map.of("fullName", "Usuario " + role, "email", email, "password", password, "role", role, "privacyNoticeAccepted", true)
                : Map.of("fullName", "Usuario " + role, "email", email, "password", password, "role", role);
        return given()
                .contentType(ContentType.JSON)
                .body(body)
                .when()
                .post("/api/auth/register")
                .then()
                .statusCode(200)
                .extract()
                .path("token");
    }

    private String login(String email, String password, String role) {
        return given()
                .contentType(ContentType.JSON)
                .body(Map.of("email", email, "password", password, "role", role))
                .when()
                .post("/api/auth/login")
                .then()
                .statusCode(200)
                .extract()
                .path("token");
    }

    @Test
    void cookieAndBearerAreEquivalentAndDivergentCredentialsAreRejected() {
        String tutorEmail = uniqueEmail("bearer-tutor");
        String vetEmail = uniqueEmail("bearer-vet");
        String tutorToken = register(tutorEmail, "TutorPass!123", "TUTOR");
        String vetToken = register(vetEmail, "VetPass!123", "VETERINARIAN");

        // 1. Cookie válido -> 200
        given().cookie("BUSCAVET_SESSION", tutorToken)
                .when().get("/api/auth/me")
                .then().statusCode(200).body("email", equalTo(tutorEmail));

        // 2. Authorization: Bearer válido -> 200 (SmallRye JWT não interfere!)
        given().header("Authorization", "Bearer " + tutorToken)
                .when().get("/api/auth/me")
                .then().statusCode(200).body("email", equalTo(tutorEmail));

        given().header("Authorization", "Bearer " + tutorToken)
                .when().get("/api/tutor/me")
                .then().statusCode(200).body("email", equalTo(tutorEmail));

        given().header("Authorization", "Bearer " + vetToken)
                .when().get("/api/vet-portal/me/requests")
                .then().statusCode(404); // Perfil vet ainda não criado, mas passou 100% na auth + role VETERINARIAN

        // 3. Mesmo usuário em Cookie e Bearer simultaneamente -> 200
        given().cookie("BUSCAVET_SESSION", tutorToken)
                .header("Authorization", "Bearer " + tutorToken)
                .when().get("/api/auth/me")
                .then().statusCode(200).body("email", equalTo(tutorEmail));

        // 4. Cookie e Bearer de identidades DIVERGENTES -> 401
        given().cookie("BUSCAVET_SESSION", tutorToken)
                .header("Authorization", "Bearer " + vetToken)
                .when().get("/api/auth/me")
                .then().statusCode(401);

        // 5. Cookie válido + Bearer inválido -> 401
        given().cookie("BUSCAVET_SESSION", tutorToken)
                .header("Authorization", "Bearer invalid.tampered")
                .when().get("/api/auth/me")
                .then().statusCode(401);

        // 6. Token inválido, adulterado e ausência de credenciais -> 401
        String tampered = tutorToken.substring(0, tutorToken.length() - 3) + "XYZ";
        given().when().get("/api/auth/me").then().statusCode(401);
        given().header("Authorization", "Bearer " + tampered).when().get("/api/auth/me").then().statusCode(401);
        given().cookie("BUSCAVET_SESSION", tampered).when().get("/api/auth/me").then().statusCode(401);

        // 7. Acesso cruzado entre papéis via Bearer -> 403
        given().header("Authorization", "Bearer " + tutorToken)
                .when().get("/api/vet-portal/me/profile")
                .then().statusCode(403);
        given().header("Authorization", "Bearer " + vetToken)
                .when().get("/api/tutor/me")
                .then().statusCode(403);
    }

    @Test
    void logoutRevokesIndividualSessionPersistedInDatabaseForCookieAndBearer() {
        String email = uniqueEmail("logout-rev");
        String password = "LogoutPass!123";
        String session1 = register(email, password, "TUTOR");
        String session2 = login(email, password, "TUTOR");

        assertNotEquals(session1, session2, "Cada login deve gerar um token com sessionId distinto");
        VerifiedSession parsed1 = tokenService.verify(session1).orElseThrow();
        VerifiedSession parsed2 = tokenService.verify(session2).orElseThrow();
        assertNotEquals(parsed1.sessionId(), parsed2.sessionId());

        // Ambas sessões funcionam antes do logout
        given().cookie("BUSCAVET_SESSION", session1).when().get("/api/auth/me").then().statusCode(200);
        given().header("Authorization", "Bearer " + session2).when().get("/api/auth/me").then().statusCode(200);

        // Logout da sessão 1 via Cookie -> revoga S1 no servidor e expira cookie no cliente
        given().cookie("BUSCAVET_SESSION", session1)
                .when().post("/api/auth/logout")
                .then()
                .statusCode(200)
                .header("Set-Cookie", containsString("Max-Age=0"));

        // Revogação persistida no repositório (sobrevive a reinicialização; guarda apenas sessionId, nunca o token cru)
        assertTrue(revokedSessionRepository.isRevoked(parsed1.sessionId()));
        assertFalse(revokedSessionRepository.isRevoked(session1));

        // Sessão 1 antiga falha com 401 tanto via Cookie quanto via Bearer
        given().cookie("BUSCAVET_SESSION", session1).when().get("/api/auth/me").then().statusCode(401);
        given().header("Authorization", "Bearer " + session1).when().get("/api/auth/me").then().statusCode(401);

        // Sessão 2 (outro dispositivo) permanece válida!
        given().header("Authorization", "Bearer " + session2).when().get("/api/auth/me").then().statusCode(200);

        // Logout da sessão 2 via Authorization: Bearer -> revoga S2 no servidor
        given().header("Authorization", "Bearer " + session2)
                .when().post("/api/auth/logout")
                .then().statusCode(200);
        given().header("Authorization", "Bearer " + session2).when().get("/api/auth/me").then().statusCode(401);

        // Novo login (sessão 3) funciona normalmente
        String session3 = login(email, password, "TUTOR");
        given().header("Authorization", "Bearer " + session3).when().get("/api/auth/me").then().statusCode(200);

        // Sessão expirada é rejeitada mesmo sem logout (usando relógio controlável)
        Clock futureClock = Clock.fixed(Instant.now().plus(Duration.ofHours(25)), ZoneOffset.UTC);
        tokenService.setClock(futureClock);
        given().header("Authorization", "Bearer " + session3).when().get("/api/auth/me").then().statusCode(401);
        given().cookie("BUSCAVET_SESSION", session3).when().get("/api/auth/me").then().statusCode(401);
    }

    @Test
    void corsAllowsConfiguredOriginsAndBlocksUnauthorizedOrigins() {
        String allowedOrigin = "https://app.buscavet.test";
        String blockedOrigin = "https://evil-attacker.example.org";

        // 1. Preflight OPTIONS para origem autorizada com método e headers permitidos
        given()
                .header("Origin", allowedOrigin)
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "Authorization, Content-Type")
                .when()
                .options("/api/auth/login")
                .then()
                .statusCode(200)
                .header("Access-Control-Allow-Origin", equalTo(allowedOrigin))
                .header("Access-Control-Allow-Credentials", equalTo("true"))
                .header("Access-Control-Allow-Methods", containsString("POST"))
                .header("Access-Control-Allow-Headers", containsString("Authorization"));

        // 2. Origem não autorizada NÃO recebe Access-Control-Allow-Origin
        given()
                .header("Origin", blockedOrigin)
                .when()
                .get("/api/establishments/status")
                .then()
                .header("Access-Control-Allow-Origin", nullValue());

        // 3. Preflight para método não permitido (TRACE): Access-Control-Allow-Methods NÃO autoriza TRACE
        given()
                .header("Origin", allowedOrigin)
                .header("Access-Control-Request-Method", "TRACE")
                .when()
                .options("/api/auth/login")
                .then()
                .header("Access-Control-Allow-Methods", org.hamcrest.Matchers.not(containsString("TRACE")));

        // 4. Requisição autenticada cross-origin com cookie de sessão em origem autorizada
        String email = uniqueEmail("cors-cookie");
        String token = register(email, "CorsPass!123", "TUTOR");
        given()
                .header("Origin", allowedOrigin)
                .cookie("BUSCAVET_SESSION", token)
                .when()
                .get("/api/auth/me")
                .then()
                .statusCode(200)
                .header("Access-Control-Allow-Origin", equalTo(allowedOrigin))
                .header("Access-Control-Allow-Credentials", equalTo("true"))
                .body("email", equalTo(email));

        // 5. Simulação de deploy atrás do proxy HTTPS do Render (same-origin via X-Forwarded-Proto/Host):
        // POST /api/auth/register com Origin HTTPS do Render deve ser aceito (200), nunca 403 CORS
        String renderEmail = uniqueEmail("render-register");
        given()
                .contentType(ContentType.JSON)
                .header("Origin", "https://buscavet-preview.onrender.com")
                .header("X-Forwarded-Proto", "https")
                .header("X-Forwarded-Host", "buscavet-preview.onrender.com")
                .body(Map.of(
                        "fullName", "Tutor Render",
                        "email", renderEmail,
                        "password", "RenderPass!123",
                        "role", "TUTOR",
                        "privacyNoticeAccepted", true
                ))
                .when()
                .post("/api/auth/register")
                .then()
                .statusCode(200)
                .body("user.email", equalTo(renderEmail));

        // 6. Origem externa maliciosa tentando POST /api/auth/register continua bloqueada com 403
        given()
                .contentType(ContentType.JSON)
                .header("Origin", blockedOrigin)
                .body(Map.of(
                        "fullName", "Atacante CrossOrigin",
                        "email", uniqueEmail("cors-evil"),
                        "password", "EvilPass!123",
                        "role", "TUTOR",
                        "privacyNoticeAccepted", true
                ))
                .when()
                .post("/api/auth/register")
                .then()
                .statusCode(403);
    }
}
