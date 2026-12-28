package br.com.buscavet.interfaces.rest;

import br.com.buscavet.infrastructure.security.JwksOidcIdTokenVerifier;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;

@QuarkusTest
@QuarkusTestResource(LocalJwksTestResource.class)
class OidcExchangeSecurityTest {

    @Inject
    JwksOidcIdTokenVerifier verifier;

    @BeforeEach
    void resetState() {
        LocalJwksTestResource.setFailJwksWith500(false);
        verifier.clearCache();
    }

    @AfterEach
    void cleanup() {
        LocalJwksTestResource.setFailJwksWith500(false);
        verifier.clearCache();
    }

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    }

    @Test
    void acceptsCryptographicallyValidIdTokenAndIssuesSession() {
        String email = uniqueEmail("oidc-valid");
        String subject = "google-sub-" + UUID.randomUUID().toString().substring(0, 8);
        String nonce = "nonce-" + UUID.randomUUID().toString().substring(0, 8);
        String state = "state-" + UUID.randomUUID().toString().substring(0, 8);

        String idToken = LocalJwksTestResource.signIdToken(
                LocalJwksTestResource.defaultHeader(),
                LocalJwksTestResource.defaultClaims(subject, email, nonce),
                LocalJwksTestResource.getValidKeyPair().getPrivate()
        );

        String sessionToken = given()
                .contentType(ContentType.JSON)
                .cookie(AuthResource.OIDC_STATE_COOKIE, state)
                .body(Map.of(
                        "provider", "GOOGLE",
                        "idToken", idToken,
                        "nonce", nonce,
                        "state", state,
                        "role", "TUTOR"
                ))
                .when()
                .post("/api/auth/oidc/exchange")
                .then()
                .statusCode(200)
                .body("token", notNullValue())
                .body("user.email", equalTo(email))
                .body("user.primaryRole", equalTo("TUTOR"))
                .body("user.photoUrl", equalTo("https://lh3.googleusercontent.com/a/buscavet-verified=s96-c"))
                .extract()
                .path("token");

        given()
                .header("Authorization", "Bearer " + sessionToken)
                .when()
                .get("/api/auth/me")
                .then()
                .statusCode(200)
                .body("email", equalTo(email));

        // BV-AUD-012: Replaying the exact same ID Token a second time must be blocked (401)
        given()
                .contentType(ContentType.JSON)
                .cookie(AuthResource.OIDC_STATE_COOKIE, state)
                .body(Map.of(
                        "provider", "GOOGLE",
                        "idToken", idToken,
                        "nonce", nonce,
                        "state", state,
                        "role", "TUTOR"
                ))
                .when()
                .post("/api/auth/oidc/exchange")
                .then()
                .statusCode(401)
                .header("Set-Cookie", Matchers.nullValue());
    }

    @Test
    void rejectsTamperedSignatureAndUntrustedSigningKey() {
        String email = uniqueEmail("oidc-tampered");
        String validToken = LocalJwksTestResource.signIdToken(
                LocalJwksTestResource.defaultHeader(),
                LocalJwksTestResource.defaultClaims("sub-tamper-1", email, "n1"),
                LocalJwksTestResource.getValidKeyPair().getPrivate()
        );
        // Tamper last characters of signature
        String tampered = validToken.substring(0, validToken.length() - 4) + "AAAA";

        given()
                .contentType(ContentType.JSON)
                .body(Map.of("provider", "GOOGLE", "idToken", tampered, "nonce", "n1", "role", "TUTOR"))
                .when()
                .post("/api/auth/oidc/exchange")
                .then()
                .statusCode(401)
                .header("Set-Cookie", Matchers.nullValue());

        // Signed with an attacker RSA key not published in JWKS
        String wrongKeyToken = LocalJwksTestResource.signIdToken(
                LocalJwksTestResource.defaultHeader(),
                LocalJwksTestResource.defaultClaims("sub-tamper-2", email, "n1"),
                LocalJwksTestResource.getUntrustedKeyPair().getPrivate()
        );

        given()
                .contentType(ContentType.JSON)
                .body(Map.of("provider", "GOOGLE", "idToken", wrongKeyToken, "nonce", "n1", "role", "TUTOR"))
                .when()
                .post("/api/auth/oidc/exchange")
                .then()
                .statusCode(401)
                .header("Set-Cookie", Matchers.nullValue());
    }

    @Test
    void rejectsExpiredTokenWrongIssuerWrongAudienceAndInvalidNonce() {
        String email = uniqueEmail("oidc-claims");

        // 1. Expired token
        Map<String, Object> expiredClaims = LocalJwksTestResource.defaultClaims("sub-exp", email, "n-ok");
        expiredClaims.put("iat", Instant.now().getEpochSecond() - 3600);
        expiredClaims.put("exp", Instant.now().getEpochSecond() - 120);
        String expiredToken = LocalJwksTestResource.signIdToken(
                LocalJwksTestResource.defaultHeader(), expiredClaims, LocalJwksTestResource.getValidKeyPair().getPrivate()
        );
        given().contentType(ContentType.JSON)
                .body(Map.of("provider", "GOOGLE", "idToken", expiredToken, "nonce", "n-ok", "role", "TUTOR"))
                .when().post("/api/auth/oidc/exchange")
                .then().statusCode(401).header("Set-Cookie", Matchers.nullValue());

        // 2. Wrong issuer
        Map<String, Object> badIssClaims = LocalJwksTestResource.defaultClaims("sub-iss", email, "n-ok");
        badIssClaims.put("iss", "https://evil-idp.example.org");
        String badIssToken = LocalJwksTestResource.signIdToken(
                LocalJwksTestResource.defaultHeader(), badIssClaims, LocalJwksTestResource.getValidKeyPair().getPrivate()
        );
        given().contentType(ContentType.JSON)
                .body(Map.of("provider", "GOOGLE", "idToken", badIssToken, "nonce", "n-ok", "role", "TUTOR"))
                .when().post("/api/auth/oidc/exchange")
                .then().statusCode(401).header("Set-Cookie", Matchers.nullValue());

        // 3. Wrong audience
        Map<String, Object> badAudClaims = LocalJwksTestResource.defaultClaims("sub-aud", email, "n-ok");
        badAudClaims.put("aud", "another-unrelated-app-client-id");
        String badAudToken = LocalJwksTestResource.signIdToken(
                LocalJwksTestResource.defaultHeader(), badAudClaims, LocalJwksTestResource.getValidKeyPair().getPrivate()
        );
        given().contentType(ContentType.JSON)
                .body(Map.of("provider", "GOOGLE", "idToken", badAudToken, "nonce", "n-ok", "role", "TUTOR"))
                .when().post("/api/auth/oidc/exchange")
                .then().statusCode(401).header("Set-Cookie", Matchers.nullValue());

        // 4. Invalid nonce
        String validNonceToken = LocalJwksTestResource.signIdToken(
                LocalJwksTestResource.defaultHeader(),
                LocalJwksTestResource.defaultClaims("sub-nonce", email, "expected-nonce-1"),
                LocalJwksTestResource.getValidKeyPair().getPrivate()
        );
        given().contentType(ContentType.JSON)
                .body(Map.of("provider", "GOOGLE", "idToken", validNonceToken, "nonce", "wrong-nonce-2", "role", "TUTOR"))
                .when().post("/api/auth/oidc/exchange")
                .then().statusCode(401).header("Set-Cookie", Matchers.nullValue());

        // 5. Divergent state cookie
        given().contentType(ContentType.JSON)
                .cookie(AuthResource.OIDC_STATE_COOKIE, "state-expected")
                .body(Map.of("provider", "GOOGLE", "idToken", validNonceToken, "nonce", "expected-nonce-1", "state", "state-forged", "role", "TUTOR"))
                .when().post("/api/auth/oidc/exchange")
                .then().statusCode(401).header("Set-Cookie", Matchers.nullValue());
    }

    @Test
    void rejectsPayloadWithoutTokenEmailOnlyUnverifiedEmailUnauthorizedProviderAndJwksFailure() {
        String email = uniqueEmail("oidc-raw");

        // 1. Payload with only email/subject (old vulnerable contract) -> 401
        given().contentType(ContentType.JSON)
                .body(Map.of(
                        "provider", "GOOGLE",
                        "email", email,
                        "fullName", "Atacante Sintético",
                        "subject", "forged-sub-123",
                        "role", "TUTOR"
                ))
                .when().post("/api/auth/oidc/exchange")
                .then().statusCode(401).header("Set-Cookie", Matchers.nullValue());

        // 2. Empty / missing idToken -> 401
        given().contentType(ContentType.JSON)
                .body(Map.of("provider", "GOOGLE", "role", "TUTOR"))
                .when().post("/api/auth/oidc/exchange")
                .then().statusCode(401).header("Set-Cookie", Matchers.nullValue());

        // 3. Unverified email (email_verified = false) -> 401
        Map<String, Object> unverifiedClaims = LocalJwksTestResource.defaultClaims("sub-unverified", email, "n2");
        unverifiedClaims.put("email_verified", false);
        String unverifiedToken = LocalJwksTestResource.signIdToken(
                LocalJwksTestResource.defaultHeader(), unverifiedClaims, LocalJwksTestResource.getValidKeyPair().getPrivate()
        );
        given().contentType(ContentType.JSON)
                .body(Map.of("provider", "GOOGLE", "idToken", unverifiedToken, "nonce", "n2", "role", "TUTOR"))
                .when().post("/api/auth/oidc/exchange")
                .then().statusCode(401).header("Set-Cookie", Matchers.nullValue());

        // 4. Unauthorized provider -> 401
        String validGoogleToken = LocalJwksTestResource.signIdToken(
                LocalJwksTestResource.defaultHeader(),
                LocalJwksTestResource.defaultClaims("sub-prov", email, "n3"),
                LocalJwksTestResource.getValidKeyPair().getPrivate()
        );
        given().contentType(ContentType.JSON)
                .body(Map.of("provider", "UNKNOWN_PROVIDER", "idToken", validGoogleToken, "nonce", "n3", "role", "TUTOR"))
                .when().post("/api/auth/oidc/exchange")
                .then().statusCode(401).header("Set-Cookie", Matchers.nullValue());

        // 5. alg=none attack -> 401
        String algNoneToken = LocalJwksTestResource.signIdToken(
                Map.of("alg", "none", "typ", "JWT"),
                LocalJwksTestResource.defaultClaims("sub-none", email, "n4"),
                null
        );
        given().contentType(ContentType.JSON)
                .body(Map.of("provider", "GOOGLE", "idToken", algNoneToken, "nonce", "n4", "role", "TUTOR"))
                .when().post("/api/auth/oidc/exchange")
                .then().statusCode(401).header("Set-Cookie", Matchers.nullValue());

        // 6. JWKS fetch failure (HTTP 500) -> fail closed with 401
        verifier.clearCache();
        LocalJwksTestResource.setFailJwksWith500(true);
        given().contentType(ContentType.JSON)
                .body(Map.of("provider", "GOOGLE", "idToken", validGoogleToken, "nonce", "n3", "role", "TUTOR"))
                .when().post("/api/auth/oidc/exchange")
                .then().statusCode(401).header("Set-Cookie", Matchers.nullValue());
    }
}
