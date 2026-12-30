package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.service.AuthService;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.hamcrest.Matchers.notNullValue;

/**
 * Security regression tests for medium/low audit findings:
 * - BV-AUD-011: Password strength policy (>=6 chars, letters+digits, weak blocklist) & /register rate limiting
 * - BV-AUD-015: Private avatar access revoked on REJECTED requests & public vet profiles pagination cap
 */
@QuarkusTest
class Phase3MediumSecurityRemediationTest {

    private static final String CLEAN_1PX_PNG =
            "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==";

    @Inject
    AuthService authService;

    @AfterEach
    void restoreRegisterRateLimit() {
        authService.setMaxRegistrationsPerWindowForTest(200);
        authService.resetRegisterRateLimit();
    }

    @Test
    void enforcesPasswordStrengthPolicyAndRegistrationRateLimit() {
        String baseEmail = "pwd-sec-" + UUID.randomUUID().toString().substring(0, 8);
        String[] weakPasswords = {
                "ab12c",             // too short (5 chars < 6)
                "123456",            // missing letter
                "onlylettersnow",    // missing digit
                "1234567890123",     // missing letter
                "password123",       // common weak blocklist
                "aaaaaaaaa1"         // low distinct char count (< 4)
        };
        for (int i = 0; i < weakPasswords.length; i++) {
            given()
                    .contentType(ContentType.JSON)
                    .body(Map.of(
                            "fullName", "Usuario Senha Fraca",
                            "email", baseEmail + "-w" + i + "@sec.buscavet.test",
                            "password", weakPasswords[i],
                            "role", "TUTOR",
                            "privacyNoticeAccepted", true
                    ))
                    .when()
                    .post("/api/auth/register")
                    .then()
                    .statusCode(400);
        }

        // Registration rate limiting: configure cap=3, 4th call from same IP must return 429 + Retry-After
        authService.resetRegisterRateLimit();
        authService.setMaxRegistrationsPerWindowForTest(3);
        String clientIp = "198.51.100.210";

        for (int i = 1; i <= 3; i++) {
            given()
                    .contentType(ContentType.JSON)
                    .header("X-Forwarded-For", clientIp)
                    .body(Map.of(
                            "fullName", "Usuario Valido " + i,
                            "email", baseEmail + "-ok" + i + "@sec.buscavet.test",
                            "password", "BuscaVetSec2026!",
                            "role", "TUTOR",
                            "privacyNoticeAccepted", true
                    ))
                    .when()
                    .post("/api/auth/register")
                    .then()
                    .statusCode(200);
        }

        given()
                .contentType(ContentType.JSON)
                .header("X-Forwarded-For", clientIp)
                .body(Map.of(
                        "fullName", "Usuario Bloqueado 4",
                        "email", baseEmail + "-ok4@sec.buscavet.test",
                        "password", "BuscaVetSec2026!",
                        "role", "TUTOR",
                        "privacyNoticeAccepted", true
                ))
                .when()
                .post("/api/auth/register")
                .then()
                .statusCode(429)
                .header("Retry-After", notNullValue());
    }

    @Test
    void revokesPrivateTutorAndPetAvatarAccessAfterRejectionAndCapsPublicProfilesPagination() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);

        Response vetReg = given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "fullName", "Dr. Avatar Privacy " + suffix,
                        "email", "vet-av-" + suffix + "@sec.buscavet.test",
                        "password", "StrongPass!2026",
                        "role", "VETERINARIAN"
                ))
                .when().post("/api/auth/register")
                .then().statusCode(200)
                .extract().response();
        String vetCookie = vetReg.getCookie("BUSCAVET_SESSION");

        long vetProfileId = ((Number) given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.ofEntries(
                        Map.entry("nome", "Dr. Avatar Privacy " + suffix),
                        Map.entry("crmv", "CRMV-SP AV-" + suffix),
                        Map.entry("email", "vet-av-" + suffix + "@sec.buscavet.test"),
                        Map.entry("telefone", "(11) 98888-7777"),
                        Map.entry("cidade", "São Paulo"),
                        Map.entry("especialidades", List.of("Clínica Geral")),
                        Map.entry("acceptsInsurance", false),
                        Map.entry("insurances", List.of()),
                        Map.entry("homeService", false),
                        Map.entry("clinicPrice", new BigDecimal("150.00")),
                        Map.entry("open24Hours", true),
                        Map.entry("weeklySchedule", List.of()),
                        Map.entry("latitude", -23.5505),
                        Map.entry("longitude", -46.6333)
                ))
                .when().put("/api/vet-portal/me/profile")
                .then().statusCode(200)
                .extract().path("id")).longValue();

        Response tutorReg = given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "fullName", "Tutor Avatar Privacy " + suffix,
                        "email", "tutor-av-" + suffix + "@sec.buscavet.test",
                        "password", "StrongPass!2026",
                        "role", "TUTOR",
                        "privacyNoticeAccepted", true
                ))
                .when().post("/api/auth/register")
                .then().statusCode(200)
                .extract().response();
        String tutorCookie = tutorReg.getCookie("BUSCAVET_SESSION");
        long tutorAccountId = ((Number) tutorReg.path("user.accountId")).longValue();

        // Tutor uploads private profile photo & creates pet with private photo
        given().cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("fullName", "Tutor Avatar Privacy " + suffix, "photoUrl", CLEAN_1PX_PNG, "marketingConsent", false))
                .when().put("/api/tutor/me")
                .then().statusCode(200);

        long petId = ((Number) given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("name", "Nina", "species", "CAT", "size", "SMALL", "photoUrl", CLEAN_1PX_PNG))
                .when().post("/api/tutor/me/pets")
                .then().statusCode(201)
                .extract().path("id")).longValue();

        // Tutor opens a PENDING request to this Vet
        long reqId = ((Number) given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "vetProfileId", vetProfileId,
                        "petId", petId,
                        "specialty", "Clínica Geral",
                        "modality", "CLINIC",
                        "urgency", "IMMEDIATE",
                        "reason", "Consulta de rotina"
                ))
                .when().post("/api/service-requests")
                .then().statusCode(201)
                .extract().path("request.id")).longValue();

        // While PENDING, Vet can view tutor & pet photos
        given().cookie("BUSCAVET_SESSION", vetCookie)
                .when().get("/api/media/avatar/tutor/{id}", tutorAccountId)
                .then().statusCode(200);
        given().cookie("BUSCAVET_SESSION", vetCookie)
                .when().get("/api/media/avatar/pet/{id}", petId)
                .then().statusCode(200);

        // Vet REJECTS the request -> private avatar access MUST be immediately revoked (403)!
        given().cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("reason", "Agenda indisponível"))
                .when().patch("/api/service-requests/{id}/reject", reqId)
                .then().statusCode(200);

        given().cookie("BUSCAVET_SESSION", vetCookie)
                .when().get("/api/media/avatar/tutor/{id}", tutorAccountId)
                .then().statusCode(403);
        given().cookie("BUSCAVET_SESSION", vetCookie)
                .when().get("/api/media/avatar/pet/{id}", petId)
                .then().statusCode(403);

        // Tutor still owns and can access own photos (200)
        given().cookie("BUSCAVET_SESSION", tutorCookie)
                .when().get("/api/media/avatar/tutor/{id}", tutorAccountId)
                .then().statusCode(200);
        given().cookie("BUSCAVET_SESSION", tutorCookie)
                .when().get("/api/media/avatar/pet/{id}", petId)
                .then().statusCode(200);

        // Public vet profiles endpoint respects pagination limit
        given()
                .queryParam("limit", 2)
                .queryParam("offset", 0)
                .when().get("/api/vet-portal/public/profiles")
                .then().statusCode(200)
                .body("size()", lessThanOrEqualTo(2));
    }
}
