package br.com.buscavet.security;

import br.com.buscavet.application.dto.AuthDtos;
import br.com.buscavet.application.service.AuthService;
import br.com.buscavet.application.service.SessionTokenService;
import br.com.buscavet.domain.model.VetAccount;
import br.com.buscavet.infrastructure.persistence.csv.CsvEstablishmentParser;
import br.com.buscavet.interfaces.rest.AuthResource;
import io.quarkus.runtime.LaunchMode;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import jakarta.ws.rs.NotAuthorizedException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@QuarkusTest
class SecurityHardeningTest {

    @Inject
    AuthService authService;

    @Inject
    SessionTokenService sessionTokenService;

    private record AuthSession(Long accountId, String email, String sessionCookie, String csrfToken) {
    }

    private AuthSession registerAccount(String prefix) {
        String email = prefix + "+" + UUID.randomUUID().toString().substring(0, 8) + "@buscavet.test";
        Response res = given()
                .contentType("application/json")
                .body("""
                        {
                          "fullName": "Dra. Segurança Teste",
                          "email": "%s",
                          "password": "SecureVetPassword#2026"
                        }
                        """.formatted(email))
                .when().post("/api/auth/register")
                .then()
                .statusCode(201)
                // BV-SEC-003: token nunca deve ser retornado no corpo JSON para JavaScript
                .body("token", nullValue())
                .body("authenticated", equalTo(true))
                .extract().response();

        String setCookieHeaders = String.join("\n", res.getHeaders().getValues("Set-Cookie"));
        assertTrue(setCookieHeaders.contains("BUSCAVET_SESSION="), "Deve emitir cookie BUSCAVET_SESSION");
        assertTrue(setCookieHeaders.contains("HttpOnly"), "Cookie de sessão deve ser HttpOnly");
        assertTrue(setCookieHeaders.contains("SameSite=Lax"), "Cookie de sessão deve ter SameSite=Lax");
        assertTrue(setCookieHeaders.contains("Max-Age="), "Cookie de sessão deve ter Max-Age explícito");
        assertTrue(setCookieHeaders.contains("BUSCAVET_CSRF="), "Deve emitir cookie BUSCAVET_CSRF");

        return new AuthSession(
                res.jsonPath().getLong("user.accountId"),
                email,
                res.getCookie(AuthResource.SESSION_COOKIE_NAME),
                res.getCookie(AuthResource.CSRF_COOKIE_NAME)
        );
    }

    // =========================================================================
    // BV-SEC-001: Account Takeover via OIDC Exchange
    // =========================================================================

    @Test
    void oidcExchangeEndpointIsRemovedAndUnverifiedOrCrossProviderOidcIsBlocked() {
        int status = given()
                .contentType("application/json")
                .body("""
                        {
                          "provider": "GOOGLE",
                          "email": "vitima@buscavet.test",
                          "fullName": "Atacante"
                        }
                        """)
                .when().post("/api/auth/oidc/exchange")
                .then()
                .extract().statusCode();
        assertTrue(status == 404 || status == 405, "POST /api/auth/oidc/exchange deve estar removido (status=" + status + ")");

        // Provedor OIDC sem email_verified=true deve ser rejeitado
        assertThrows(NotAuthorizedException.class, () ->
                authService.loginWithVerifiedOidc(
                        "GOOGLE",
                        "unverified@buscavet.test",
                        "Unverified User",
                        "google-sub-unverified-001",
                        false));

        // Conta local existente via EMAIL não pode ser sequestrada silenciosamente por login OIDC com mesmo e-mail
        AuthSession local = registerAccount("anti-takeover");
        assertThrows(NotAuthorizedException.class, () ->
                authService.loginWithVerifiedOidc(
                        "GOOGLE",
                        local.email(),
                        "Attacker",
                        "google-sub-attacker-002",
                        true));
    }

    // =========================================================================
    // BV-SEC-002: Segredo JWT hardcoded e validação de produção
    // =========================================================================

    @Test
    void rejectsWeakOrPlaceholderJwtSecretInProductionModeAndRejectsForgedLegacyTokens() {
        assertThrows(IllegalStateException.class, () ->
                SessionTokenService.validateSecret("", LaunchMode.NORMAL));
        assertThrows(IllegalStateException.class, () ->
                SessionTokenService.validateSecret("short-secret", LaunchMode.NORMAL));
        assertThrows(IllegalStateException.class, () ->
                SessionTokenService.validateSecret("buscavet-dev-change-this-secret-key-2026", LaunchMode.NORMAL));
        assertThrows(IllegalStateException.class, () ->
                SessionTokenService.validateSecret("local-dev-ephemeral-signing-key-not-for-production-32bytes!", LaunchMode.NORMAL));

        // Chave com entropia e tamanho adequados deve passar
        String strong = "x9K!mP2$vL8@qR4#wZ7^nB3&cT6*yF1%hJ5+dG0=sA";
        assertDoesNotThrow(() -> SessionTokenService.validateSecret(strong, LaunchMode.NORMAL));

        // Token forjado com o antigo segredo hardcoded não pode autenticar
        String forgedHeader = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String forgedPayload = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("{\"iss\":\"buscavet-api\",\"aud\":\"buscavet-web\",\"sub\":\"1\",\"role\":\"ADMIN\",\"jti\":\"forged\",\"iat\":1700000000,\"exp\":9999999999}")
                        .getBytes(StandardCharsets.UTF_8));
        given()
                .header("Authorization", "Bearer " + forgedHeader + "." + forgedPayload + ".invalidsig")
                .when().get("/api/auth/me")
                .then()
                .statusCode(401);
    }

    // =========================================================================
    // BV-SEC-003 & BV-SEC-008: CSRF Double-Submit, Logout Revocation e XSS
    // =========================================================================

    @Test
    void enforcesCsrfProtectionOnCookieMutationsAndRevokesSessionOnLogout() {
        AuthSession session = registerAccount("csrf-logout");

        // Sessão válida funciona em GET /api/auth/me
        given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, session.sessionCookie())
                .when().get("/api/auth/me")
                .then()
                .statusCode(200)
                .body("email", equalTo(session.email()));

        // Mutação autenticada por cookie SEM cabeçalho X-CSRF-Token deve retornar 403
        given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, session.sessionCookie())
                .cookie(AuthResource.CSRF_COOKIE_NAME, session.csrfToken())
                .contentType("application/json")
                .body("""
                        {
                          "nome": "Tentativa CSRF",
                          "crmv": "CRMV-SP CSRF-1",
                          "email": "%s",
                          "telefone": "(19) 98888-1111",
                          "cidade": "Campinas",
                          "especialidades": ["Clínica Geral"],
                          "latitude": -22.9056,
                          "longitude": -47.0608
                        }
                        """.formatted(session.email()))
                .when().put("/api/vet-portal/me/profile")
                .then()
                .statusCode(403);

        // Mutação COM X-CSRF-Token correspondente deve funcionar
        given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, session.sessionCookie())
                .cookie(AuthResource.CSRF_COOKIE_NAME, session.csrfToken())
                .header("X-CSRF-Token", session.csrfToken())
                .contentType("application/json")
                .body("""
                        {
                          "nome": "Dra. CSRF OK",
                          "crmv": "CRMV-SP CSRF-1",
                          "email": "%s",
                          "telefone": "(19) 98888-1111",
                          "cidade": "Campinas",
                          "especialidades": ["Clínica Geral"],
                          "latitude": -22.9056,
                          "longitude": -47.0608
                        }
                        """.formatted(session.email()))
                .when().put("/api/vet-portal/me/profile")
                .then()
                .statusCode(200)
                .body("nome", equalTo("Dra. CSRF OK"));

        // Logout revoga jti no servidor (BV-SEC-008)
        given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, session.sessionCookie())
                .cookie(AuthResource.CSRF_COOKIE_NAME, session.csrfToken())
                .header("X-CSRF-Token", session.csrfToken())
                .when().post("/api/auth/logout")
                .then()
                .statusCode(200)
                .body("authenticated", equalTo(false));

        // Reuso do cookie de sessão capturado ANTES do logout deve falhar com 401!
        given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, session.sessionCookie())
                .when().get("/api/auth/me")
                .then()
                .statusCode(401);
    }

    @Test
    void frontendFilesHaveNoUnsafeInnerHtmlOrLocalStorageAuthTokensAndHaveMapLibreSri() throws Exception {
        Path resourcesDir = Path.of("src/main/resources/META-INF/resources");
        String vetHomeJs = Files.readString(resourcesDir.resolve("js/vet-home.js"), StandardCharsets.UTF_8);
        String mainJs = Files.readString(resourcesDir.resolve("js/main.js"), StandardCharsets.UTF_8);
        String indexHtml = Files.readString(resourcesDir.resolve("index.html"), StandardCharsets.UTF_8);
        String vetHomeHtml = Files.readString(resourcesDir.resolve("vet-home.html"), StandardCharsets.UTF_8);

        assertFalse(vetHomeJs.contains(".innerHTML"), "vet-home.js não deve usar innerHTML (BV-SEC-003)");
        assertFalse(vetHomeJs.contains("localStorage.setItem(TOKEN_KEY"), "vet-home.js não deve gravar token no localStorage");
        assertFalse(mainJs.contains("localStorage.setItem(TOKEN_KEY"), "main.js não deve gravar token no localStorage");
        assertTrue(indexHtml.contains("integrity=\"sha384-"), "index.html deve incluir SRI no MapLibre (BV-SEC-016)");
        assertTrue(vetHomeHtml.contains("integrity=\"sha384-"), "vet-home.html deve incluir SRI no MapLibre (BV-SEC-016)");
        assertFalse(indexHtml.contains("<script>"), "index.html não deve conter script inline para manter CSP rígida (BV-SEC-011)");
    }

    // =========================================================================
    // BV-SEC-006: Redação de senhas e tokens em toString() / logs
    // =========================================================================

    @Test
    void sensitiveDtosAndModelsRedactPasswordsHashesAndTokensInToString() {
        AuthDtos.RegisterRequest reg = new AuthDtos.RegisterRequest("Teste", "a@b.test", "MySuperSecret!123");
        AuthDtos.LoginRequest login = new AuthDtos.LoginRequest("a@b.test", "MySuperSecret!123");
        VetAccount account = new VetAccount(1L, "a@b.test", "Teste", "$2a$12$abcdefghijklmnopqrstuv1234567890",
                "EMAIL", null, Instant.now());
        AuthDtos.IssuedSession issued = new AuthDtos.IssuedSession(
                "eyJhbGciOiJIUzI1NiJ9.secretpayload.signature",
                new AuthDtos.AuthUserResponse(1L, "Teste", "a@b.test", "EMAIL", false, null));

        assertFalse(reg.toString().contains("MySuperSecret!123"));
        assertFalse(login.toString().contains("MySuperSecret!123"));
        assertFalse(account.toString().contains("$2a$12$"));
        assertFalse(issued.toString().contains("secretpayload"));
    }

    // =========================================================================
    // BV-SEC-009: CORS restritivo (nunca reflete origem não autorizada)
    // =========================================================================

    @Test
    void corsAllowsConfiguredOriginAndBlocksUntrustedOrigin() {
        given()
                .header("Origin", "https://app.buscavet.test")
                .when().get("/api/specialties")
                .then()
                .statusCode(200)
                .header("Access-Control-Allow-Origin", equalTo("https://app.buscavet.test"));

        given()
                .header("Origin", "https://evil-attacker.example")
                .when().get("/api/specialties")
                .then()
                .header("Access-Control-Allow-Origin", not(equalTo("https://evil-attacker.example")));
    }

    // =========================================================================
    // BV-SEC-011: Headers de segurança HTTP e Cache-Control: no-store
    // =========================================================================

    @Test
    void responsesIncludeSecurityHeadersHstsOnHttpsAndNoStoreOnPrivateEndpoints() {
        AuthSession session = registerAccount("headers-check");

        Response res = given()
                .header("X-Forwarded-Proto", "https")
                .cookie(AuthResource.SESSION_COOKIE_NAME, session.sessionCookie())
                .when().get("/api/auth/me")
                .then()
                .statusCode(200)
                .header("X-Content-Type-Options", equalTo("nosniff"))
                .header("X-Frame-Options", equalTo("DENY"))
                .header("Referrer-Policy", equalTo("strict-origin-when-cross-origin"))
                .header("Permissions-Policy", containsString("geolocation=(self)"))
                .header("Strict-Transport-Security", containsString("max-age=31536000"))
                .header("Cache-Control", containsString("no-store"))
                .header("Content-Security-Policy", containsString("frame-ancestors 'none'"))
                .header("Content-Security-Policy", not(containsString("script-src 'self' 'unsafe-inline'")))
                .extract().response();

        assertNotNull(res.getHeader("Content-Security-Policy"));
    }

    // =========================================================================
    // BV-SEC-014, BV-SEC-015, BV-SEC-021: Privacidade, Isolamento, Validação
    // =========================================================================

    @Test
    void enforcesAccountIsolationInputValidationPrivacyAndCleanProfileDeletion() {
        AuthSession vetA = registerAccount("vet-a");
        AuthSession vetB = registerAccount("vet-b");

        // Senha fraca (<10 chars) deve retornar 400
        given()
                .contentType("application/json")
                .body("""
                        {
                          "fullName": "Fraca",
                          "email": "fraca@buscavet.test",
                          "password": "short"
                        }
                        """)
                .when().post("/api/auth/register")
                .then()
                .statusCode(400);

        // Coordenada fora do intervalo [-90, 90] deve retornar 400
        given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, vetA.sessionCookie())
                .cookie(AuthResource.CSRF_COOKIE_NAME, vetA.csrfToken())
                .header("X-CSRF-Token", vetA.csrfToken())
                .contentType("application/json")
                .body("""
                        {
                          "nome": "Dra. Vet A",
                          "crmv": "CRMV-SP VETA-1",
                          "email": "%s",
                          "cidade": "Campinas",
                          "latitude": 99.5,
                          "longitude": -47.06
                        }
                        """.formatted(vetA.email()))
                .when().put("/api/vet-portal/me/profile")
                .then()
                .statusCode(400);

        // Vet A configura perfil público com atendimento domiciliar (privacidade de coordenadas)
        Long vetAProfileId = given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, vetA.sessionCookie())
                .cookie(AuthResource.CSRF_COOKIE_NAME, vetA.csrfToken())
                .header("X-CSRF-Token", vetA.csrfToken())
                .contentType("application/json")
                .body("""
                        {
                          "nome": "Dra. Vet A",
                          "crmv": "CRMV-SP VETA-1",
                          "email": "%s",
                          "telefone": "(19) 97777-2222",
                          "cidade": "Campinas",
                          "especialidades": ["Clínica Geral"],
                          "homeService": true,
                          "open24Hours": true,
                          "latitude": -22.905678,
                          "longitude": -47.060812
                        }
                        """.formatted(vetA.email()))
                .when().put("/api/vet-portal/me/profile")
                .then()
                .statusCode(200)
                .extract().jsonPath().getLong("id");

        // Endpoint público NÃO deve expor e-mail privado e deve aproximar coordenadas de homeService
        Response publicRes = given()
                .queryParam("page", 0)
                .queryParam("size", 50)
                .when().get("/api/vet-portal/public/profiles")
                .then()
                .statusCode(200)
                .extract().response();

        List<java.util.Map<String, Object>> profiles = publicRes.jsonPath().getList("$");
        java.util.Map<String, Object> vetAPublic = profiles.stream()
                .filter(p -> ((Number) p.get("id")).longValue() == vetAProfileId)
                .findFirst()
                .orElseThrow();
        assertNull(vetAPublic.get("email"), "Perfil público não deve expor e-mail pessoal (BV-SEC-014)");
        assertEquals(Boolean.TRUE, vetAPublic.get("approximateLocation"));
        assertEquals(-22.91, ((Number) vetAPublic.get("latitude")).doubleValue(), 0.0001);
        assertEquals(-47.06, ((Number) vetAPublic.get("longitude")).doubleValue(), 0.0001);

        // Tutor envia solicitação pública com tentativa de XSS -> armazenada como texto puro seguro
        Long requestId = given()
                .contentType("application/json")
                .body("""
                        {
                          "tutorName": "<img src=x onerror=alert(1)>Tutor",
                          "petName": "<script>alert(1)</script>Rex",
                          "petSpecies": "Cão",
                          "serviceType": "Consulta",
                          "notes": "Detalhes seguros"
                        }
                        """)
                .when().post("/api/vet-portal/public/profiles/{id}/service-requests", vetAProfileId)
                .then()
                .statusCode(201)
                .extract().jsonPath().getLong("id");

        // Vet B NÃO pode alterar status da solicitação pertencente a Vet A (isolamento entre contas)
        given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, vetB.sessionCookie())
                .cookie(AuthResource.CSRF_COOKIE_NAME, vetB.csrfToken())
                .header("X-CSRF-Token", vetB.csrfToken())
                .contentType("application/json")
                .body("{\"status\":\"ACEITO\"}")
                .when().patch("/api/vet-portal/me/service-requests/{id}/status", requestId)
                .then()
                .statusCode(404);

        // Payload nulo/inválido no PATCH deve retornar 400 (não 500 NPE — BV-SEC-015)
        given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, vetA.sessionCookie())
                .cookie(AuthResource.CSRF_COOKIE_NAME, vetA.csrfToken())
                .header("X-CSRF-Token", vetA.csrfToken())
                .contentType("application/json")
                .body("{}")
                .when().patch("/api/vet-portal/me/service-requests/{id}/status", requestId)
                .then()
                .statusCode(400);

        // Vet A pode atualizar e excluir o próprio perfil limpando solicitações órfãs (BV-SEC-021)
        given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, vetA.sessionCookie())
                .cookie(AuthResource.CSRF_COOKIE_NAME, vetA.csrfToken())
                .header("X-CSRF-Token", vetA.csrfToken())
                .contentType("application/json")
                .body("{\"status\":\"ACEITO\"}")
                .when().patch("/api/vet-portal/me/service-requests/{id}/status", requestId)
                .then()
                .statusCode(200)
                .body("status", equalTo("ACEITO"));

        given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, vetA.sessionCookie())
                .cookie(AuthResource.CSRF_COOKIE_NAME, vetA.csrfToken())
                .header("X-CSRF-Token", vetA.csrfToken())
                .when().delete("/api/vet-portal/me/profile")
                .then()
                .statusCode(204);
    }

    // =========================================================================
    // BV-SEC-017: Sanitização de URLs (rejeita javascript:, data:, vbscript:)
    // =========================================================================

    @Test
    void csvParserSanitizesDangerousWebsiteSchemes() {
        assertNull(CsvEstablishmentParser.sanitizeHttpUrl("javascript:alert(1)"));
        assertNull(CsvEstablishmentParser.sanitizeHttpUrl("JAVASCRIPT:alert(document.cookie)"));
        assertNull(CsvEstablishmentParser.sanitizeHttpUrl("data:text/html,<script>alert(1)</script>"));
        assertEquals("https://clinica.example.com/sobre",
                CsvEstablishmentParser.sanitizeHttpUrl("https://clinica.example.com/sobre"));
        assertEquals("http://clinica.example.com",
                CsvEstablishmentParser.sanitizeHttpUrl("http://clinica.example.com"));
        assertNull(CsvEstablishmentParser.sanitizeHttpUrl("clinica.example.com"));
    }

    // =========================================================================
    // Regressão Funcional Completa: Login, Perfil Completo, Agenda, Convênios,
    // Solicitações, Static Pages + Headers CSP/No-Store
    // =========================================================================

    @Test
    void validatesEndToEndLoginPortalScheduleInsurancesAndStaticHeaders() {
        // 1. Páginas públicas e privadas servidas com CSP e nosniff; vet-home com no-store
        given()
                .when().get("/")
                .then()
                .statusCode(200)
                .header("Content-Security-Policy", containsString("frame-ancestors 'none'"))
                .header("X-Content-Type-Options", equalTo("nosniff"))
                .header("X-Frame-Options", equalTo("DENY"));

        given()
                .when().get("/vet-home.html")
                .then()
                .statusCode(200)
                .header("Content-Security-Policy", containsString("script-src 'self' https://unpkg.com"))
                .header("Cache-Control", containsString("no-store"));

        given()
                .when().get("/js/theme-init.js")
                .then()
                .statusCode(200)
                .header("X-Content-Type-Options", equalTo("nosniff"));

        // 2. Cadastro + duplicidade com resposta neutra (anti-enumeração) + login + senha incorreta
        AuthSession registered = registerAccount("e2e-portal");

        given()
                .contentType("application/json")
                .body("""
                        {
                          "fullName": "Duplicado",
                          "email": "%s",
                          "password": "AnotherStrongPassword#2026"
                        }
                        """.formatted(registered.email()))
                .when().post("/api/auth/register")
                .then()
                .statusCode(400)
                .body("message", not(containsString("já cadastrado")));

        given()
                .contentType("application/json")
                .body("""
                        {
                          "email": "%s",
                          "password": "WrongPassword#2026"
                        }
                        """.formatted(registered.email()))
                .when().post("/api/auth/login")
                .then()
                .statusCode(401);

        Response loginRes = given()
                .contentType("application/json")
                .body("""
                        {
                          "email": "%s",
                          "password": "SecureVetPassword#2026"
                        }
                        """.formatted(registered.email()))
                .when().post("/api/auth/login")
                .then()
                .statusCode(200)
                .body("authenticated", equalTo(true))
                .body("token", nullValue())
                .extract().response();

        String sessionCookie = loginRes.getCookie(AuthResource.SESSION_COOKIE_NAME);
        String csrfCookie = loginRes.getCookie(AuthResource.CSRF_COOKIE_NAME);

        // 3. Salvar perfil completo (especialidades, convênios, agenda semanal, coordenadas)
        Long profileId = given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, sessionCookie)
                .cookie(AuthResource.CSRF_COOKIE_NAME, csrfCookie)
                .header("X-CSRF-Token", csrfCookie)
                .contentType("application/json")
                .body("""
                        {
                          "nome": "Dra. Funcional Completa",
                          "crmv": "CRMV-SP FUNC-99",
                          "email": "%s",
                          "telefone": "(19) 99123-4567",
                          "cidade": "Campinas",
                          "especialidades": ["Clínica Geral", "Cirurgia"],
                          "acceptsInsurance": true,
                          "insurances": ["Petlove", "PortoPet"],
                          "homeService": false,
                          "open24Hours": false,
                          "weeklySchedule": [
                            {"dayOfWeek": "MONDAY", "enabled": true, "startTime": "08:00", "endTime": "18:00"},
                            {"dayOfWeek": "TUESDAY", "enabled": true, "startTime": "09:00", "endTime": "17:00"}
                          ],
                          "latitude": -22.9056,
                          "longitude": -47.0608
                        }
                        """.formatted(registered.email()))
                .when().put("/api/vet-portal/me/profile")
                .then()
                .statusCode(200)
                .body("acceptsInsurance", equalTo(true))
                .body("insurances.size()", equalTo(2))
                .body("weeklySchedule.size()", equalTo(2))
                .extract().jsonPath().getLong("id");

        // 4. Criar solicitação pública + consultar na caixa de entrada do veterinário
        given()
                .contentType("application/json")
                .body("""
                        {
                          "tutorName": "Maria Silva",
                          "petName": "Thor",
                          "petSpecies": "Cão",
                          "serviceType": "Consulta",
                          "insuranceName": "Petlove",
                          "notes": "Retorno anual"
                        }
                        """)
                .when().post("/api/vet-portal/public/profiles/{id}/service-requests", profileId)
                .then()
                .statusCode(201);

        given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, sessionCookie)
                .when().get("/api/vet-portal/me/service-requests")
                .then()
                .statusCode(200)
                .body("size()", equalTo(1))
                .body("[0].tutorName", equalTo("Maria Silva"))
                .body("[0].insuranceName", equalTo("Petlove"))
                .header("Cache-Control", containsString("no-store"));
    }
}
