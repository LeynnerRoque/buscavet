package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.service.AuthService;
import br.com.buscavet.domain.model.enums.AccountRole;
import br.com.buscavet.domain.model.templates.VetAccount;
import br.com.buscavet.domain.repository.VetAccountRepository;
import br.com.buscavet.infrastructure.security.InMemoryLoginRateLimiter;
import io.quarkus.elytron.security.common.BcryptUtil;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;

/**
 * End-to-end verification of the updated 6-character minimum password policy
 * for new registrations and full backwards-compatible login for legacy accounts.
 */
@QuarkusTest
class PasswordPolicyAndCompatibilityTest {

    @Inject
    AuthService authService;

    @Inject
    VetAccountRepository accountRepository;

    @Inject
    InMemoryLoginRateLimiter loginRateLimiter;

    @BeforeEach
    void resetLimits() {
        authService.resetRegisterRateLimit();
        loginRateLimiter.reset();
    }

    @AfterEach
    void cleanupLimits() {
        authService.resetRegisterRateLimit();
        loginRateLimiter.reset();
    }

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@policy.buscavet.test";
    }

    @Transactional
    void seedHistoricalAccount(String email, String rawPassword, String provider) {
        Instant now = Instant.now();
        String hash = rawPassword == null ? null : BcryptUtil.bcryptHash(rawPassword.toCharArray());
        accountRepository.save(new VetAccount(
                null,
                email,
                "Conta Legada",
                hash,
                provider,
                "EMAIL".equals(provider) ? email : "oidc-sub-" + UUID.randomUUID(),
                null,
                Set.of(AccountRole.TUTOR),
                now,
                false,
                now,
                now
        ));
    }

    @Test
    void registrationEnforcesSixTo128CharacterBoundsAndComplexity() {
        // 5 chars -> rejected (400)
        given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "fullName", "Usuario Cinco",
                        "email", uniqueEmail("reg-5"),
                        "password", "ab12c",
                        "role", "TUTOR",
                        "privacyNoticeAccepted", true
                ))
                .when().post("/api/auth/register")
                .then().statusCode(400);

        // 129 chars -> rejected (400)
        given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "fullName", "Usuario 129",
                        "email", uniqueEmail("reg-129"),
                        "password", "Ab1!" + "x".repeat(125),
                        "role", "TUTOR",
                        "privacyNoticeAccepted", true
                ))
                .when().post("/api/auth/register")
                .then().statusCode(400);

        // 6 chars failing complexity -> rejected (400)
        for (String invalid6 : List.of("abcdef", "123456", "aaaaa1")) {
            given()
                    .contentType(ContentType.JSON)
                    .body(Map.of(
                            "fullName", "Usuario Invalido 6",
                            "email", uniqueEmail("reg-inv6"),
                            "password", invalid6,
                            "role", "TUTOR",
                            "privacyNoticeAccepted", true
                    ))
                    .when().post("/api/auth/register")
                    .then().statusCode(400);
        }

        // Valid lengths: 6, 7, 8, 9, 10 and 128 chars -> accepted (200) and able to log in
        List<String> validPasswords = List.of(
                "vet123",                      // 6 chars
                "vet1234",                     // 7 chars
                "vet12345",                    // 8 chars
                "vet123456",                   // 9 chars
                "vet1234567",                  // 10 chars
                "Ab1!" + "z".repeat(124)       // 128 chars
        );

        for (int i = 0; i < validPasswords.size(); i++) {
            String pwd = validPasswords.get(i);
            String email = uniqueEmail("reg-ok-" + pwd.length());
            given()
                    .contentType(ContentType.JSON)
                    .body(Map.of(
                            "fullName", "Usuario Valido " + pwd.length(),
                            "email", email,
                            "password", pwd,
                            "role", "TUTOR",
                            "privacyNoticeAccepted", true
                    ))
                    .when().post("/api/auth/register")
                    .then().statusCode(200);

            given()
                    .contentType(ContentType.JSON)
                    .header("X-Forwarded-For", "198.51.100." + (10 + i))
                    .body(Map.of("email", email, "password", pwd, "role", "TUTOR"))
                    .when().post("/api/auth/login")
                    .then().statusCode(200);
        }
    }

    @Test
    void loginAuthenticatesLegacyAccountsOfAllLengthsWithoutApplyingRegistrationRules() {
        List<String> legacyPasswords = List.of(
                "legado",          // 6 chars (legacy without digits — proves login skips register rules)
                "vet123",          // 6 chars
                "vet1234",         // 7 chars
                "vet12345",        // 8 chars
                "vet123456",       // 9 chars
                "vet1234567",      // 10 chars
                "ClinicaVet2026!"  // > 10 chars
        );

        for (int i = 0; i < legacyPasswords.size(); i++) {
            String pwd = legacyPasswords.get(i);
            String email = uniqueEmail("legacy-" + i);
            seedHistoricalAccount(email, pwd, "EMAIL");

            given()
                    .contentType(ContentType.JSON)
                    .header("X-Forwarded-For", "203.0.113." + (20 + i))
                    .body(Map.of("email", email, "password", pwd, "role", "TUTOR"))
                    .when().post("/api/auth/login")
                    .then().statusCode(200);
        }
    }

    @Test
    void loginPreservesSpacesAccentsSymbolsAndRejectsWrongEmptyAndOidcAccounts() {
        // Spaces preserved exactly (no trim)
        String spaceEmail = uniqueEmail("spaces");
        String spacePwd = "  vet 26  ";
        seedHistoricalAccount(spaceEmail, spacePwd, "EMAIL");

        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.71")
                .body(Map.of("email", spaceEmail, "password", spacePwd, "role", "TUTOR"))
                .when().post("/api/auth/login")
                .then().statusCode(200);

        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.72")
                .body(Map.of("email", spaceEmail, "password", spacePwd.trim(), "role", "TUTOR"))
                .when().post("/api/auth/login")
                .then().statusCode(401)
                .body("message", equalTo("E-mail ou senha inválidos."));

        // Unicode accents preserved
        String accentEmail = uniqueEmail("accents");
        String accentPwd = "CãoPét26";
        seedHistoricalAccount(accentEmail, accentPwd, "EMAIL");

        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.73")
                .body(Map.of("email", accentEmail, "password", accentPwd, "role", "TUTOR"))
                .when().post("/api/auth/login")
                .then().statusCode(200);

        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.74")
                .body(Map.of("email", accentEmail, "password", "CaoPet26", "role", "TUTOR"))
                .when().post("/api/auth/login")
                .then().statusCode(401);

        // Symbols preserved
        String symEmail = uniqueEmail("symbols");
        String symPwd = "V@t#26!$%";
        seedHistoricalAccount(symEmail, symPwd, "EMAIL");

        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.75")
                .body(Map.of("email", symEmail, "password", symPwd, "role", "TUTOR"))
                .when().post("/api/auth/login")
                .then().statusCode(200);

        // Wrong password -> 401 generic
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.76")
                .body(Map.of("email", symEmail, "password", "Errada123", "role", "TUTOR"))
                .when().post("/api/auth/login")
                .then().statusCode(401)
                .body("message", equalTo("E-mail ou senha inválidos."));

        // Empty password -> 400
        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.77")
                .body(Map.of("email", symEmail, "password", "", "role", "TUTOR"))
                .when().post("/api/auth/login")
                .then().statusCode(400);

        // OIDC account without password_hash -> 401 generic (no NPE / no enumeration)
        String oidcEmail = uniqueEmail("oidc-null");
        seedHistoricalAccount(oidcEmail, null, "GOOGLE");

        given().contentType(ContentType.JSON)
                .header("X-Forwarded-For", "198.51.100.78")
                .body(Map.of("email", oidcEmail, "password", "Qualquer123", "role", "TUTOR"))
                .when().post("/api/auth/login")
                .then().statusCode(401)
                .body("message", equalTo("E-mail ou senha inválidos."));
    }

    @Test
    void blocklistRejectsCommonSixToNineCharPasswordsWithoutFalsePositivesOrBreakingLegacyLogin() {
        List<String> blockedPasswords = List.of(
                "abc123",
                "senha1",
                "senha123",
                "admin123",
                "123456",
                "1234567",
                "12345678",
                "qwerty",
                "password",
                "123abc",
                // Case & surrounding whitespace variations
                "ABC123",
                "Senha123",
                "Admin123",
                "  SENHA1  "
        );

        for (int i = 0; i < blockedPasswords.size(); i++) {
            given()
                    .contentType(ContentType.JSON)
                    .body(Map.of(
                            "fullName", "Usuario Blocklist " + i,
                            "email", uniqueEmail("blk-rej-" + i),
                            "password", blockedPasswords.get(i),
                            "role", "TUTOR",
                            "privacyNoticeAccepted", true
                    ))
                    .when().post("/api/auth/register")
                    .then().statusCode(400);
        }

        // Strong 6, 7, 8 char passwords + symbols/spaces/accents + longer strong passwords containing common words
        List<String> strongPasswords = List.of(
                "K9m@x2",         // strong 6 chars
                "R7p#q4z",        // strong 7 chars
                "M4t!v8nK",       // strong 8 chars
                "  R9!m 2  ",     // strong with leading/trailing/internal spaces
                "Pét@92",         // strong 6 chars with accent + symbol
                "R9!senha#7",     // longer strong password containing "senha" (must NOT false-positive)
                "K8@password!2"   // longer strong password containing "password" (must NOT false-positive)
        );

        for (int i = 0; i < strongPasswords.size(); i++) {
            String pwd = strongPasswords.get(i);
            String email = uniqueEmail("blk-ok-" + i);
            given()
                    .contentType(ContentType.JSON)
                    .body(Map.of(
                            "fullName", "Usuario Forte " + i,
                            "email", email,
                            "password", pwd,
                            "role", "TUTOR",
                            "privacyNoticeAccepted", true
                    ))
                    .when().post("/api/auth/register")
                    .then().statusCode(200);

            // Must authenticate with exact password (case/spaces/accents preserved)
            given()
                    .contentType(ContentType.JSON)
                    .header("X-Forwarded-For", "198.51.100." + (100 + i))
                    .body(Map.of("email", email, "password", pwd, "role", "TUTOR"))
                    .when().post("/api/auth/login")
                    .then().statusCode(200);
        }

        // Legacy accounts whose historical password is now in the blocklist MUST still authenticate on login
        for (int i = 0; i < 2; i++) {
            String legacyPwd = i == 0 ? "abc123" : "senha1";
            String legacyEmail = uniqueEmail("blk-legacy-" + i);
            seedHistoricalAccount(legacyEmail, legacyPwd, "EMAIL");

            given()
                    .contentType(ContentType.JSON)
                    .header("X-Forwarded-For", "203.0.113." + (120 + i))
                    .body(Map.of("email", legacyEmail, "password", legacyPwd, "role", "TUTOR"))
                    .when().post("/api/auth/login")
                    .then().statusCode(200);
        }
    }
}
