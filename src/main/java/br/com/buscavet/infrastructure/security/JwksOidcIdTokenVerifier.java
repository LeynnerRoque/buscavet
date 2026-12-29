package br.com.buscavet.infrastructure.security;

import br.com.buscavet.domain.model.templates.VerifiedOidcIdentity;
import br.com.buscavet.domain.port.OidcIdTokenVerifier;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.core.Response;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Cryptographic OIDC ID Token verifier backed by provider JWKS endpoints.
 * Supports RS256/RS384/RS512 and ES256/ES384/ES512 and fails closed on any verification or JWKS retrieval error.
 */
@ApplicationScoped
@Slf4j
public class JwksOidcIdTokenVerifier implements OidcIdTokenVerifier {

    private static final Set<String> ALLOWED_ALGS = Set.of("RS256", "RS384", "RS512", "ES256", "ES384", "ES512");
    private static final long CLOCK_SKEW_SECONDS = 30L;
    private static final long MAX_FUTURE_IAT_SECONDS = 60L;

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private volatile Clock clock = Clock.systemUTC();

    private final String googleJwksUri;
    private final String googleIssuers;
    private final Optional<String> googleClientId;

    private final String microsoftJwksUri;
    private final String microsoftIssuers;
    private final Optional<String> microsoftClientId;

    private final long jwksCacheTtlSeconds;
    private final Map<String, CachedJwks> jwksCache = new ConcurrentHashMap<>();
    private final Cache<String, Instant> consumedIdTokens = Caffeine.newBuilder()
            .maximumSize(20_000)
            .expireAfterWrite(Duration.ofHours(2))
            .build();

    @Inject
    public JwksOidcIdTokenVerifier(
            ObjectMapper objectMapper,
            @ConfigProperty(name = "buscavet.auth.oidc.google.jwks-uri", defaultValue = "https://www.googleapis.com/oauth2/v3/certs") String googleJwksUri,
            @ConfigProperty(name = "buscavet.auth.oidc.google.issuers", defaultValue = "https://accounts.google.com,accounts.google.com") String googleIssuers,
            @ConfigProperty(name = "buscavet.auth.oidc.google.client-id") Optional<String> googleClientId,
            @ConfigProperty(name = "buscavet.auth.oidc.microsoft.jwks-uri", defaultValue = "https://login.microsoftonline.com/common/discovery/v2.0/keys") String microsoftJwksUri,
            @ConfigProperty(name = "buscavet.auth.oidc.microsoft.issuers", defaultValue = "https://login.microsoftonline.com/common/v2.0") String microsoftIssuers,
            @ConfigProperty(name = "buscavet.auth.oidc.microsoft.client-id") Optional<String> microsoftClientId,
            @ConfigProperty(name = "buscavet.auth.oidc.jwks-cache-ttl-seconds", defaultValue = "300") long jwksCacheTtlSeconds) {
        this.objectMapper = objectMapper;
        this.googleJwksUri = googleJwksUri;
        this.googleIssuers = googleIssuers;
        this.googleClientId = googleClientId;
        this.microsoftJwksUri = microsoftJwksUri;
        this.microsoftIssuers = microsoftIssuers;
        this.microsoftClientId = microsoftClientId;
        this.jwksCacheTtlSeconds = Math.max(5L, jwksCacheTtlSeconds);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    /**
     * Package/test helper to inject a deterministic Clock.
     */
    public void setClock(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    /**
     * Clears cached JWKS entries (useful in tests or key rotation scenarios).
     */
    public void clearCache() {
        jwksCache.clear();
        consumedIdTokens.invalidateAll();
        consumedIdTokens.cleanUp();
    }

    @Override
    public VerifiedOidcIdentity verify(String providerRaw, String idToken, String expectedNonce) {
        if (providerRaw == null || providerRaw.isBlank()) {
            throw unauthorized("Provedor OIDC obrigatório.");
        }
        if (idToken == null || idToken.isBlank()) {
            throw unauthorized("ID Token OIDC obrigatório.");
        }

        String provider = providerRaw.trim().toUpperCase(Locale.ROOT);
        ProviderPolicy policy = resolvePolicy(provider);

        String[] parts = idToken.trim().split("\\.");
        if (parts.length != 3 || parts[0].isBlank() || parts[1].isBlank() || parts[2].isBlank()) {
            throw unauthorized("ID Token OIDC malformado.");
        }

        JsonNode header = parseJsonSegment(parts[0], "cabeçalho do ID Token inválido.");
        JsonNode claims = parseJsonSegment(parts[1], "payload do ID Token inválido.");

        String alg = textOrNull(header, "alg");
        if (alg == null || !ALLOWED_ALGS.contains(alg)) {
            log.warn("OIDC_VERIFY_FAILED provider={} reason=unsupported_alg alg={}", provider, alg);
            throw unauthorized("Algoritmo de assinatura OIDC não autorizado.");
        }
        String kid = textOrNull(header, "kid");

        // 1. Cryptographic signature verification via provider JWKS
        byte[] signingInput = (parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII);
        byte[] signatureBytes = decodeBase64Url(parts[2], "assinatura do ID Token inválida.");
        verifySignatureWithJwks(provider, policy.jwksUri(), alg, kid, signingInput, signatureBytes);

        // 2. Standard OIDC claims validation
        Instant now = Instant.now(clock);

        String issuer = textOrNull(claims, "iss");
        if (issuer == null || !policy.allowedIssuers().contains(issuer)) {
            log.warn("OIDC_VERIFY_FAILED provider={} reason=invalid_issuer", provider);
            throw unauthorized("Emissor (iss) do ID Token não autorizado.");
        }

        if (!audienceMatches(claims.get("aud"), policy.clientId())) {
            log.warn("OIDC_VERIFY_FAILED provider={} reason=invalid_audience", provider);
            throw unauthorized("Audiência (aud) do ID Token não corresponde à aplicação.");
        }

        Long expEpoch = longOrNull(claims, "exp");
        if (expEpoch == null) {
            throw unauthorized("Claim exp ausente no ID Token.");
        }
        Instant expiresAt = Instant.ofEpochSecond(expEpoch);
        if (now.isAfter(expiresAt.plusSeconds(CLOCK_SKEW_SECONDS))) {
            throw unauthorized("ID Token OIDC expirado.");
        }

        Long nbfEpoch = longOrNull(claims, "nbf");
        if (nbfEpoch != null && now.plusSeconds(CLOCK_SKEW_SECONDS).isBefore(Instant.ofEpochSecond(nbfEpoch))) {
            throw unauthorized("ID Token OIDC ainda não é válido (nbf).");
        }

        Long iatEpoch = longOrNull(claims, "iat");
        if (iatEpoch == null) {
            throw unauthorized("Claim iat ausente no ID Token.");
        }
        Instant issuedAt = Instant.ofEpochSecond(iatEpoch);
        if (issuedAt.isAfter(now.plusSeconds(MAX_FUTURE_IAT_SECONDS))) {
            throw unauthorized("Horário de emissão (iat) do ID Token inválido.");
        }
        if (issuedAt.isAfter(expiresAt)) {
            throw unauthorized("Claims iat/exp inconsistentes no ID Token.");
        }

        String tokenNonce = textOrNull(claims, "nonce");
        if (expectedNonce != null && !expectedNonce.isBlank()) {
            if (tokenNonce == null || !constantTimeEquals(expectedNonce.trim(), tokenNonce)) {
                log.warn("OIDC_VERIFY_FAILED provider={} reason=invalid_nonce", provider);
                throw unauthorized("Nonce do ID Token inválido ou ausente.");
            }
        }

        String subject = textOrNull(claims, "sub");
        if (subject == null || subject.isBlank()) {
            throw unauthorized("Claim sub ausente no ID Token.");
        }

        String email = textOrNull(claims, "email");
        if (email == null || email.isBlank()) {
            email = textOrNull(claims, "preferred_username");
        }
        if (email == null || email.isBlank()) {
            throw unauthorized("E-mail não comprovado no ID Token.");
        }

        boolean emailVerified = extractEmailVerified(claims);
        if (!emailVerified) {
            log.warn("OIDC_VERIFY_FAILED provider={} reason=email_not_verified", provider);
            throw unauthorized("E-mail da conta OIDC não foi verificado pelo provedor.");
        }

        String fullName = textOrNull(claims, "name");
        String pictureUrl = textOrNull(claims, "picture");

        // Anti-replay protection: each verified ID Token (by jti or SHA-256 digest) can only be exchanged once
        String jti = textOrNull(claims, "jti");
        String replayKey = provider + ":" + (jti != null && !jti.isBlank() ? "jti:" + jti.trim() : "sha256:" + sha256Hex(idToken.trim()));
        Instant existingExp = consumedIdTokens.asMap().putIfAbsent(replayKey, expiresAt);
        if (existingExp != null) {
            log.warn("OIDC_VERIFY_FAILED provider={} reason=token_replay", provider);
            throw unauthorized("ID Token OIDC já utilizado (replay bloqueado).");
        }

        return new VerifiedOidcIdentity(
                provider,
                subject.trim(),
                email.trim().toLowerCase(Locale.ROOT),
                true,
                fullName,
                pictureUrl,
                issuer,
                policy.clientId(),
                tokenNonce,
                issuedAt,
                expiresAt
        );
    }

    private ProviderPolicy resolvePolicy(String provider) {
        if ("GOOGLE".equals(provider)) {
            String clientId = googleClientId.map(String::trim).filter(s -> !s.isBlank()).orElse(null);
            if (clientId == null || isPlaceholderSecret(clientId)) {
                log.warn("OIDC_VERIFY_FAILED provider=GOOGLE reason=client_id_not_configured");
                throw unauthorized("Provedor OIDC Google não configurado com client_id válido.");
            }
            return new ProviderPolicy(googleJwksUri, parseCommaSet(googleIssuers), clientId);
        }
        if ("MICROSOFT".equals(provider)) {
            String clientId = microsoftClientId.map(String::trim).filter(s -> !s.isBlank()).orElse(null);
            if (clientId == null || isPlaceholderSecret(clientId)) {
                log.warn("OIDC_VERIFY_FAILED provider=MICROSOFT reason=client_id_not_configured");
                throw unauthorized("Provedor OIDC Microsoft não configurado com client_id válido.");
            }
            return new ProviderPolicy(microsoftJwksUri, parseCommaSet(microsoftIssuers), clientId);
        }
        log.warn("OIDC_VERIFY_FAILED provider={} reason=unauthorized_provider", provider);
        throw unauthorized("Provedor OIDC não autorizado.");
    }

    private void verifySignatureWithJwks(
            String provider,
            String jwksUri,
            String alg,
            String kid,
            byte[] signingInput,
            byte[] signatureBytes) {
        Map<String, PublicKey> keys = getJwksKeys(provider, jwksUri, false);
        PublicKey key = selectKey(keys, kid, alg);
        if (key == null) {
            // Force refresh once in case provider rotated keys
            keys = getJwksKeys(provider, jwksUri, true);
            key = selectKey(keys, kid, alg);
        }
        if (key == null) {
            log.warn("OIDC_VERIFY_FAILED provider={} reason=key_not_found kid={}", provider, kid);
            throw unauthorized("Chave pública OIDC correspondente não encontrada no JWKS.");
        }

        if (!verifyCryptographicSignature(key, alg, signingInput, signatureBytes)) {
            log.warn("OIDC_VERIFY_FAILED provider={} reason=invalid_signature kid={}", provider, kid);
            throw unauthorized("Assinatura criptográfica do ID Token inválida.");
        }
    }

    private Map<String, PublicKey> getJwksKeys(String provider, String jwksUri, boolean forceRefresh) {
        Instant now = Instant.now(clock);
        CachedJwks cached = jwksCache.get(jwksUri);
        if (!forceRefresh && cached != null && now.isBefore(cached.expiresAt())) {
            return cached.keysByKid();
        }
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(jwksUri))
                    .timeout(Duration.ofSeconds(5))
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200 || response.body() == null || response.body().isBlank()) {
                log.warn("OIDC_JWKS_FETCH_FAILED provider={} status={}", provider, response.statusCode());
                throw unauthorized("Falha segura ao obter chaves JWKS do provedor OIDC.");
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode keysNode = root.get("keys");
            if (keysNode == null || !keysNode.isArray() || keysNode.isEmpty()) {
                throw unauthorized("Conjunto JWKS vazio ou inválido.");
            }
            Map<String, PublicKey> parsed = new HashMap<>();
            int unnamedIdx = 0;
            for (JsonNode jwk : keysNode) {
                String use = textOrNull(jwk, "use");
                if (use != null && !"sig".equalsIgnoreCase(use)) {
                    continue;
                }
                PublicKey pk = parseJwkPublicKey(jwk);
                if (pk != null) {
                    String keyId = textOrNull(jwk, "kid");
                    parsed.put(keyId != null ? keyId : "__unnamed_" + (unnamedIdx++), pk);
                }
            }
            if (parsed.isEmpty()) {
                throw unauthorized("Nenhuma chave pública de assinatura utilizável encontrada no JWKS.");
            }
            jwksCache.put(jwksUri, new CachedJwks(Map.copyOf(parsed), now.plusSeconds(jwksCacheTtlSeconds)));
            return parsed;
        } catch (NotAuthorizedException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("OIDC_JWKS_FETCH_ERROR provider={} errorType={}", provider, ex.getClass().getSimpleName());
            throw unauthorized("Falha segura ao validar chaves JWKS do provedor OIDC.");
        }
    }

    private PublicKey selectKey(Map<String, PublicKey> keys, String kid, String alg) {
        String expectedFamily = alg.startsWith("RS") ? "RSA" : "EC";
        if (kid != null && !kid.isBlank()) {
            PublicKey exact = keys.get(kid);
            if (exact != null && expectedFamily.equalsIgnoreCase(exact.getAlgorithm())) {
                return exact;
            }
            return null;
        }
        List<PublicKey> matching = keys.values().stream()
                .filter(k -> expectedFamily.equalsIgnoreCase(k.getAlgorithm()))
                .toList();
        return matching.size() == 1 ? matching.get(0) : null;
    }

    private PublicKey parseJwkPublicKey(JsonNode jwk) {
        try {
            String kty = textOrNull(jwk, "kty");
            if ("RSA".equalsIgnoreCase(kty)) {
                String nB64 = textOrNull(jwk, "n");
                String eB64 = textOrNull(jwk, "e");
                if (nB64 == null || eB64 == null) {
                    return null;
                }
                BigInteger modulus = new BigInteger(1, Base64.getUrlDecoder().decode(nB64));
                BigInteger exponent = new BigInteger(1, Base64.getUrlDecoder().decode(eB64));
                return KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(modulus, exponent));
            }
            if ("EC".equalsIgnoreCase(kty)) {
                String crv = textOrNull(jwk, "crv");
                String xB64 = textOrNull(jwk, "x");
                String yB64 = textOrNull(jwk, "y");
                if (crv == null || xB64 == null || yB64 == null) {
                    return null;
                }
                String stdCurve = switch (crv) {
                    case "P-256" -> "secp256r1";
                    case "P-384" -> "secp384r1";
                    case "P-521" -> "secp521r1";
                    default -> null;
                };
                if (stdCurve == null) {
                    return null;
                }
                AlgorithmParameters params = AlgorithmParameters.getInstance("EC");
                params.init(new ECGenParameterSpec(stdCurve));
                ECParameterSpec ecSpec = params.getParameterSpec(ECParameterSpec.class);
                ECPoint point = new ECPoint(
                        new BigInteger(1, Base64.getUrlDecoder().decode(xB64)),
                        new BigInteger(1, Base64.getUrlDecoder().decode(yB64))
                );
                return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(point, ecSpec));
            }
            return null;
        } catch (Exception ex) {
            return null;
        }
    }

    private boolean verifyCryptographicSignature(PublicKey publicKey, String alg, byte[] signingInput, byte[] signatureBytes) {
        try {
            String jcaAlg = switch (alg) {
                case "RS256" -> "SHA256withRSA";
                case "RS384" -> "SHA384withRSA";
                case "RS512" -> "SHA512withRSA";
                case "ES256" -> "SHA256withECDSAinP1363Format";
                case "ES384" -> "SHA384withECDSAinP1363Format";
                case "ES512" -> "SHA512withECDSAinP1363Format";
                default -> throw unauthorized("Algoritmo OIDC não suportado.");
            };
            Signature verifier = Signature.getInstance(jcaAlg);
            verifier.initVerify(publicKey);
            verifier.update(signingInput);
            return verifier.verify(signatureBytes);
        } catch (NotAuthorizedException ex) {
            throw ex;
        } catch (Exception ex) {
            return false;
        }
    }

    private JsonNode parseJsonSegment(String b64Url, String errorMsg) {
        try {
            byte[] decoded = Base64.getUrlDecoder().decode(b64Url);
            JsonNode node = objectMapper.readTree(decoded);
            if (node == null || !node.isObject()) {
                throw unauthorized(errorMsg);
            }
            return node;
        } catch (NotAuthorizedException ex) {
            throw ex;
        } catch (Exception ex) {
            throw unauthorized(errorMsg);
        }
    }

    private byte[] decodeBase64Url(String b64Url, String errorMsg) {
        try {
            return Base64.getUrlDecoder().decode(b64Url);
        } catch (Exception ex) {
            throw unauthorized(errorMsg);
        }
    }

    private static boolean audienceMatches(JsonNode audNode, String expectedClientId) {
        if (audNode == null || audNode.isNull() || expectedClientId == null || expectedClientId.isBlank()) {
            return false;
        }
        if (audNode.isTextual()) {
            return expectedClientId.equals(audNode.asText());
        }
        if (audNode.isArray()) {
            for (JsonNode elem : audNode) {
                if (elem.isTextual() && expectedClientId.equals(elem.asText())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean extractEmailVerified(JsonNode claims) {
        JsonNode node = claims.get("email_verified");
        if (node == null || node.isNull()) {
            return false;
        }
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        if (node.isTextual()) {
            return "true".equalsIgnoreCase(node.asText().trim());
        }
        return false;
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }

    private static Long longOrNull(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (value.isIntegralNumber()) {
            return value.asLong();
        }
        if (value.isNumber()) {
            return (long) value.asDouble();
        }
        return null;
    }

    private static Set<String> parseCommaSet(String raw) {
        if (raw == null || raw.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .collect(Collectors.toSet());
    }

    private static boolean isPlaceholderSecret(String value) {
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.startsWith("placeholder-") || lower.equals("local-dev-placeholder");
    }

    private static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to hash OIDC token for replay protection", ex);
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        byte[] ba = a.getBytes(StandardCharsets.UTF_8);
        byte[] bb = b.getBytes(StandardCharsets.UTF_8);
        return java.security.MessageDigest.isEqual(ba, bb);
    }

    private static NotAuthorizedException unauthorized(String message) {
        return new NotAuthorizedException(message, Response.status(Response.Status.UNAUTHORIZED).build());
    }

    private record ProviderPolicy(String jwksUri, Set<String> allowedIssuers, String clientId) {}

    private record CachedJwks(Map<String, PublicKey> keysByKid, Instant expiresAt) {}
}
