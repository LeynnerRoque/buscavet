package br.com.buscavet.interfaces.rest;

import com.sun.net.httpserver.HttpServer;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Ephemeral local JWKS HTTP server with fictitious RSA-2048 keys for deterministic OIDC cryptographic tests.
 */
public class LocalJwksTestResource implements QuarkusTestResourceLifecycleManager {

    public static final String TEST_KID = "sim-test-rsa-key-1";
    public static final String TEST_CLIENT_ID = "buscavet-test-google-client-id";
    public static final String TEST_ISSUER = "https://accounts.google.com";

    private static volatile HttpServer server;
    private static volatile KeyPair validKeyPair;
    private static volatile KeyPair untrustedKeyPair;
    private static volatile boolean failJwksWith500 = false;

    public static void setFailJwksWith500(boolean fail) {
        failJwksWith500 = fail;
    }

    public static KeyPair getValidKeyPair() {
        return validKeyPair;
    }

    public static KeyPair getUntrustedKeyPair() {
        return untrustedKeyPair;
    }

    @Override
    public Map<String, String> start() {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            validKeyPair = kpg.generateKeyPair();
            untrustedKeyPair = kpg.generateKeyPair();

            RSAPublicKey pub = (RSAPublicKey) validKeyPair.getPublic();
            String jwksJson = buildJwksJson(TEST_KID, pub);

            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/jwks", exchange -> {
                if (failJwksWith500) {
                    byte[] body = "{\"error\":\"jwks_unavailable\"}".getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(500, body.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(body);
                    }
                    return;
                }
                byte[] body = jwksJson.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(body);
                }
            });
            server.start();
            int port = server.getAddress().getPort();

            Map<String, String> props = new LinkedHashMap<>();
            props.put("buscavet.auth.oidc.google.jwks-uri", "http://127.0.0.1:" + port + "/jwks");
            props.put("buscavet.auth.oidc.google.client-id", TEST_CLIENT_ID);
            props.put("buscavet.auth.oidc.google.issuers", TEST_ISSUER);
            props.put("buscavet.auth.oidc.jwks-cache-ttl-seconds", "5");
            return props;
        } catch (Exception ex) {
            throw new RuntimeException("Failed to start local JWKS test server", ex);
        }
    }

    @Override
    public void stop() {
        failJwksWith500 = false;
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    public static String signIdToken(Map<String, Object> header, Map<String, Object> claims, PrivateKey signingKey) {
        try {
            String headerJson = toJson(header);
            String claimsJson = toJson(claims);
            String h64 = b64Url(headerJson.getBytes(StandardCharsets.UTF_8));
            String p64 = b64Url(claimsJson.getBytes(StandardCharsets.UTF_8));
            String signingInput = h64 + "." + p64;
            if (signingKey == null) {
                return signingInput + ".";
            }
            Signature sig = Signature.getInstance("SHA256withRSA");
            sig.initSign(signingKey);
            sig.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + b64Url(sig.sign());
        } catch (Exception ex) {
            throw new RuntimeException("Failed to sign test ID token", ex);
        }
    }

    public static Map<String, Object> defaultHeader() {
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "RS256");
        header.put("typ", "JWT");
        header.put("kid", TEST_KID);
        return header;
    }

    public static Map<String, Object> defaultClaims(String subject, String email, String nonce) {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", TEST_ISSUER);
        claims.put("aud", TEST_CLIENT_ID);
        claims.put("sub", subject);
        claims.put("email", email);
        claims.put("email_verified", true);
        claims.put("name", "Usuario OIDC Verificado");
        claims.put("picture", "https://lh3.googleusercontent.com/a/buscavet-verified=s96-c");
        claims.put("iat", now - 5);
        claims.put("exp", now + 600);
        if (nonce != null) {
            claims.put("nonce", nonce);
        }
        return claims;
    }

    private static String buildJwksJson(String kid, RSAPublicKey pub) {
        String n = b64Url(unsignedBytes(pub.getModulus()));
        String e = b64Url(unsignedBytes(pub.getPublicExponent()));
        return "{\"keys\":[{\"kty\":\"RSA\",\"use\":\"sig\",\"alg\":\"RS256\",\"kid\":\"" + kid
                + "\",\"n\":\"" + n + "\",\"e\":\"" + e + "\"}]}";
    }

    private static byte[] unsignedBytes(BigInteger value) {
        byte[] raw = value.toByteArray();
        if (raw.length > 1 && raw[0] == 0) {
            byte[] stripped = new byte[raw.length - 1];
            System.arraycopy(raw, 1, stripped, 0, stripped.length);
            return stripped;
        }
        return raw;
    }

    private static String b64Url(byte[] raw) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    private static String toJson(Map<String, Object> map) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            if (!first) sb.append(",");
            first = false;
            sb.append("\"").append(escape(entry.getKey())).append("\":");
            Object val = entry.getValue();
            if (val == null) {
                sb.append("null");
            } else if (val instanceof Boolean || val instanceof Number) {
                sb.append(val);
            } else {
                sb.append("\"").append(escape(String.valueOf(val))).append("\"");
            }
        }
        sb.append("}");
        return sb.toString();
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
