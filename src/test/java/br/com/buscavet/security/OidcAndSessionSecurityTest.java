package br.com.buscavet.security;

import br.com.buscavet.application.service.AuthService;
import br.com.buscavet.application.service.SessionTokenService;
import br.com.buscavet.domain.repository.TokenRevocationRepository;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.ws.rs.NotAuthorizedException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testes abrangentes de segurança OIDC, validação de claims JWT, rotação de segredos,
 * proteção contra replay e guardrail fail-closed de todos os endpoints privados/mutáveis.
 */
@QuarkusTest
class OidcAndSessionSecurityTest {

    private static final String TEST_SECRET_V1 = "rotation-secret-v1-with-at-least-32-bytes-entropy!!";
    private static final String TEST_SECRET_V2 = "rotation-secret-v2-with-at-least-32-bytes-entropy!!";

    @Inject
    AuthService authService;

    @Inject
    ObjectMapper objectMapper;

    @Test
    void rejectsInvalidOidcCallbacksAndUnsupportedProviders() {
        // Provedor desconhecido nunca inicia fluxo externo
        given()
                .redirects().follow(false)
                .when().get("/api/auth/oidc/evil-provider/start")
                .then()
                .statusCode(303)
                .header("Location", containsString("authError=unsupported_provider"));

        // Callbacks OIDC sem sessão/state válido nunca autenticam (nunca 200 nem emitindo BUSCAVET_SESSION)
        for (String path : new String[]{
                "/api/auth/oidc/google/callback",
                "/api/auth/oidc/microsoft/callback",
                "/api/auth/oidc/google/callback?state=tampered-state&code=fake-code",
                "/api/auth/oidc/microsoft/callback?state=tampered-state&code=fake-code"
        }) {
            var response = given()
                    .redirects().follow(false)
                    .when().get(path)
                    .then()
                    .extract().response();
            assertTrue(response.statusCode() != 200, "Callback OIDC sem state válido não pode retornar 200: " + path);
            String cookies = String.join(";", response.getHeaders().getValues("Set-Cookie"));
            assertFalse(cookies.contains("BUSCAVET_SESSION="), "Callback inválido não pode emitir BUSCAVET_SESSION: " + path);
        }
    }

    @Test
    void rejectsUnverifiedEmailAndCrossProviderAccountLinking() {
        String email = "oidc-sec-" + UUID.randomUUID().toString().substring(0, 8) + "@buscavet.test";

        // 1. E-mail não verificado deve falhar
        assertThrows(NotAuthorizedException.class, () ->
                authService.loginWithVerifiedOidc("GOOGLE", email, "Vet Google", "sub-g-1", false));

        // 2. Login legítimo verificado com Google cria conta vinculada a GOOGLE
        var googleSession = authService.loginWithVerifiedOidc("GOOGLE", email, "Vet Google", "sub-g-1", true);
        assertEquals("GOOGLE", googleSession.user().provider());

        // 3. Tentativa de outro provedor (MICROSOFT) usando o mesmo e-mail é bloqueada (anti pre-account takeover)
        assertThrows(NotAuthorizedException.class, () ->
                authService.loginWithVerifiedOidc("MICROSOFT", email, "Vet MS", "sub-ms-999", true));
    }

    @Test
    void rejectsExpiredFutureWrongIssuerWrongAudienceTamperedAlgAndReplayedJwtAndSupportsRotation() throws Exception {
        InMemoryRevocationRepo revocations = new InMemoryRevocationRepo();
        SessionTokenService v1 = new SessionTokenService(
                Optional.of(TEST_SECRET_V1), Optional.empty(), 3600L, "buscavet-api", "buscavet-web", objectMapper, revocations);
        SessionTokenService v2 = new SessionTokenService(
                Optional.of(TEST_SECRET_V2), Optional.of(TEST_SECRET_V1), 3600L, "buscavet-api", "buscavet-web", objectMapper, revocations);

        // 1. Token válido assinado com V1 continua válido após rotação para V2 (previousSecret = V1)
        String tokenV1 = v1.issueToken(42L, "VET");
        var verifiedAfterRotation = v2.verifyAndExtractClaims(tokenV1);
        assertNotNull(verifiedAfterRotation);
        assertEquals(42L, verifiedAfterRotation.accountId());

        // 2. Replay pós-revogação (logout) deve ser bloqueado imediatamente
        v2.revokeToken(tokenV1);
        assertNull(v2.verifyAndExtractClaims(tokenV1), "Token revogado não pode ser reutilizado (replay)");

        long now = Instant.now().getEpochSecond();

        // 3. Token expirado (exp no passado)
        String expired = signCustomJwt(
                "{\"alg\":\"HS256\",\"typ\":\"JWT\"}",
                "{\"iss\":\"buscavet-api\",\"aud\":\"buscavet-web\",\"sub\":\"42\",\"role\":\"VET\",\"jti\":\"j1\",\"iat\":" + (now - 7200) + ",\"nbf\":" + (now - 7200) + ",\"exp\":" + (now - 60) + "}",
                TEST_SECRET_V2);
        assertNull(v2.verifyAndExtractClaims(expired), "Token expirado deve ser rejeitado");

        // 4. Token com nbf no futuro
        String notBeforeFuture = signCustomJwt(
                "{\"alg\":\"HS256\",\"typ\":\"JWT\"}",
                "{\"iss\":\"buscavet-api\",\"aud\":\"buscavet-web\",\"sub\":\"42\",\"role\":\"VET\",\"jti\":\"j2\",\"iat\":" + now + ",\"nbf\":" + (now + 3600) + ",\"exp\":" + (now + 7200) + "}",
                TEST_SECRET_V2);
        assertNull(v2.verifyAndExtractClaims(notBeforeFuture), "Token com nbf no futuro deve ser rejeitado");

        // 5. Emissor (iss) incorreto
        String wrongIssuer = signCustomJwt(
                "{\"alg\":\"HS256\",\"typ\":\"JWT\"}",
                "{\"iss\":\"attacker-issuer\",\"aud\":\"buscavet-web\",\"sub\":\"42\",\"role\":\"VET\",\"jti\":\"j3\",\"iat\":" + now + ",\"nbf\":" + now + ",\"exp\":" + (now + 3600) + "}",
                TEST_SECRET_V2);
        assertNull(v2.verifyAndExtractClaims(wrongIssuer), "Token com iss incorreto deve ser rejeitado");

        // 6. Audiência (aud) incorreta
        String wrongAud = signCustomJwt(
                "{\"alg\":\"HS256\",\"typ\":\"JWT\"}",
                "{\"iss\":\"buscavet-api\",\"aud\":\"other-service\",\"sub\":\"42\",\"role\":\"VET\",\"jti\":\"j4\",\"iat\":" + now + ",\"nbf\":" + now + ",\"exp\":" + (now + 3600) + "}",
                TEST_SECRET_V2);
        assertNull(v2.verifyAndExtractClaims(wrongAud), "Token com aud incorreta deve ser rejeitado");

        // 7. Confusão de algoritmo (alg=none / alg=RS256)
        String algNone = signCustomJwt(
                "{\"alg\":\"none\",\"typ\":\"JWT\"}",
                "{\"iss\":\"buscavet-api\",\"aud\":\"buscavet-web\",\"sub\":\"42\",\"role\":\"ADMIN\",\"jti\":\"j5\",\"iat\":" + now + ",\"nbf\":" + now + ",\"exp\":" + (now + 3600) + "}",
                TEST_SECRET_V2);
        assertNull(v2.verifyAndExtractClaims(algNone), "Token alg=none deve ser rejeitado");

        String algRs256 = signCustomJwt(
                "{\"alg\":\"RS256\",\"typ\":\"JWT\"}",
                "{\"iss\":\"buscavet-api\",\"aud\":\"buscavet-web\",\"sub\":\"42\",\"role\":\"ADMIN\",\"jti\":\"j6\",\"iat\":" + now + ",\"nbf\":" + now + ",\"exp\":" + (now + 3600) + "}",
                TEST_SECRET_V2);
        assertNull(v2.verifyAndExtractClaims(algRs256), "Token alg=RS256 deve ser rejeitado");
    }

    @Test
    void enforcesFailClosedGuardrailAcrossAllPrivateAndAdminEndpointsAndExposesReadinessHealth() {
        // Readiness health check ativo com backend de rate limiting
        given()
                .when().get("/q/health/ready")
                .then()
                .statusCode(200)
                .body("status", equalTo("UP"));

        // Todos os endpoints privados/administrativos devem falhar fechados (401) para anônimos (BV-SEC-020)
        given().when().get("/api/auth/me").then().statusCode(401);
        given().when().get("/api/vet-portal/me/profile").then().statusCode(401);
        given().contentType("application/json").body("{}").when().put("/api/vet-portal/me/profile").then().statusCode(401);
        given().when().delete("/api/vet-portal/me/profile").then().statusCode(401);
        given().when().get("/api/vet-portal/me/service-requests").then().statusCode(401);
        given().contentType("application/json").body("{\"status\":\"ACEITO\"}")
                .when().patch("/api/vet-portal/me/service-requests/1/status").then().statusCode(401);
        String minimalVetJson = """
                {
                  "nome": "Anônimo",
                  "crmv": "CRMV-SP 000",
                  "email": "anon@buscavet.test",
                  "cidade": "Campinas",
                  "latitude": -22.9,
                  "longitude": -47.0,
                  "especialidades": [1]
                }
                """;
        given().contentType("application/json").body(minimalVetJson).when().post("/api/veterinarians").then().statusCode(401);
        given().contentType("application/json").body(minimalVetJson).when().put("/api/veterinarians/1").then().statusCode(401);
        given().when().delete("/api/veterinarians/1").then().statusCode(401);
        given().when().post("/api/establishments/reload").then().statusCode(401);
    }

    private static String signCustomJwt(String headerJson, String payloadJson, String secret) throws Exception {
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
        String signingInput = enc.encodeToString(headerJson.getBytes(StandardCharsets.UTF_8))
                + "."
                + enc.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sig = enc.encodeToString(mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8)));
        return signingInput + "." + sig;
    }

    private static final class InMemoryRevocationRepo implements TokenRevocationRepository {
        private final Set<String> revoked = ConcurrentHashMap.newKeySet();

        @Override
        public void revoke(String jti, Instant expiresAt) {
            revoked.add(jti);
        }

        @Override
        public boolean isRevoked(String jti) {
            return revoked.contains(jti);
        }

        @Override
        public void purgeExpired(Instant now) {
        }
    }
}
