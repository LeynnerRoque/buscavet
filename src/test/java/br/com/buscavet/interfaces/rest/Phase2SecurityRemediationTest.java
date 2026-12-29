package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.service.PhotoUrlValidator;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.CRC32;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Security regression tests for Phase 2 hardening:
 * - BV-AUD-007: Open Redirect blocking, image magic bytes validation, and EXIF/metadata stripping
 * - BV-AUD-008: Browser session token omitted from JSON response (HttpOnly cookie only) + Cache-Control: no-store
 * - BV-AUD-009: Global HTTP security headers & restrictive CSP without script unsafe-inline
 */
@QuarkusTest
class Phase2SecurityRemediationTest {

    private String registerAndGetCookie(String role) {
        String email = role.toLowerCase() + "-p2-" + UUID.randomUUID().toString().substring(0, 8) + "@sec.buscavet.test";
        return given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "fullName", "Usuario Fase2 " + role,
                        "email", email,
                        "password", "StrongPass!2026",
                        "role", role,
                        "privacyNoticeAccepted", true
                ))
                .when()
                .post("/api/auth/register")
                .then()
                .statusCode(200)
                .extract()
                .cookie("BUSCAVET_SESSION");
    }

    // =========================================================================
    // BV-AUD-007: Open Redirect, Magic Bytes & EXIF/Metadata Stripping
    // =========================================================================
    @Test
    void blocksArbitraryExternalUrlsAndFakeImagePayloads() {
        String vetCookie = registerAndGetCookie("VETERINARIAN");
        String tutorCookie = registerAndGetCookie("TUTOR");
        String suffix = UUID.randomUUID().toString().substring(0, 6);

        // External phishing / tracking URL rejected on both Vet profile and Tutor profile
        given().cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(vetProfilePayload(suffix, "https://evil-phishing.example/redirect"))
                .when().put("/api/vet-portal/me/profile")
                .then().statusCode(400);

        given().cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("fullName", "Tutor Test", "photoUrl", "https://evil-phishing.example/track.png", "marketingConsent", false))
                .when().put("/api/tutor/me")
                .then().statusCode(400);

        // OIDC external sanitizer also rejects untrusted domains and http://
        assertNull(PhotoUrlValidator.sanitizeExternalPictureUrl("https://evil.example/avatar.jpg"));
        assertNull(PhotoUrlValidator.sanitizeExternalPictureUrl("http://lh3.googleusercontent.com/a/insecure"));
        assertTrue(PhotoUrlValidator.isTrustedOidcAvatarUrl("https://lh3.googleusercontent.com/a/valid=s96-c"));
        assertTrue(PhotoUrlValidator.isTrustedOidcAvatarUrl("https://graph.microsoft.com/v1.0/me/photo/$value"));
        assertFalse(PhotoUrlValidator.isTrustedOidcAvatarUrl("https://lh3.googleusercontent.com.evil.example/a/fake"));

        // Disguised HTML pretending to be PNG rejected (400)
        String disguisedHtml = "data:image/png;base64," + Base64.getEncoder().encodeToString("<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8));
        given().cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(vetProfilePayload(suffix, disguisedHtml))
                .when().put("/api/vet-portal/me/profile")
                .then().statusCode(400);

        // Disguised PNG bytes declared as JPEG rejected (400)
        String pngDeclaredAsJpeg = "data:image/jpeg;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==";
        given().cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("fullName", "Tutor Test", "photoUrl", pngDeclaredAsJpeg, "marketingConsent", false))
                .when().put("/api/tutor/me")
                .then().statusCode(400);
    }

    @Test
    void stripsExifMetadataFromUploadedJpegAndPngAndServesWithSandboxCsp() throws Exception {
        String vetCookie = registerAndGetCookie("VETERINARIAN");
        String suffix = UUID.randomUUID().toString().substring(0, 6);

        // 1. Build a real JPEG with an injected synthetic APP1 EXIF/GPS segment
        byte[] jpegWithExif = createJpegWithSyntheticExif("Exif\0\0GPS_PRIVATE_COORDINATE_12345");
        String jpegDataUrl = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpegWithExif);

        Response saveJpegRes = given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(vetProfilePayload(suffix, jpegDataUrl))
                .when()
                .put("/api/vet-portal/me/profile")
                .then()
                .statusCode(200)
                .extract()
                .response();

        long vetProfileId = ((Number) saveJpegRes.path("id")).longValue();
        String storedJpegDataUrl = saveJpegRes.path("photoUrl");
        assertTrue(storedJpegDataUrl.startsWith("data:image/jpeg;base64,"));
        byte[] storedJpegBytes = Base64.getDecoder().decode(storedJpegDataUrl.substring("data:image/jpeg;base64,".length()));
        assertTrue(PhotoUrlValidator.matchesMagicBytes("image/jpeg", storedJpegBytes));
        String storedJpegLatin1 = new String(storedJpegBytes, StandardCharsets.ISO_8859_1);
        assertFalse(storedJpegLatin1.contains("GPS_PRIVATE_COORDINATE_12345"), "EXIF/GPS privado deve ser removido do JPEG");

        // Avatar endpoint serves the sanitized image with nosniff and sandbox CSP
        byte[] servedBytes = given()
                .when()
                .get("/api/media/avatar/vet/{id}", vetProfileId)
                .then()
                .statusCode(200)
                .header("X-Content-Type-Options", equalTo("nosniff"))
                .header("Content-Security-Policy", equalTo("default-src 'none'; sandbox"))
                .extract()
                .asByteArray();
        assertFalse(new String(servedBytes, StandardCharsets.ISO_8859_1).contains("GPS_PRIVATE_COORDINATE_12345"));

        // 2. Build a real PNG with an injected tEXt metadata chunk and confirm it is stripped
        byte[] pngWithMetadata = createPngWithTextMetadata("Author", "PRIVATE_EXIF_COMMENT_98765");
        String pngDataUrl = "data:image/png;base64," + Base64.getEncoder().encodeToString(pngWithMetadata);
        String storedPngDataUrl = given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(vetProfilePayload(suffix, pngDataUrl))
                .when()
                .put("/api/vet-portal/me/profile")
                .then()
                .statusCode(200)
                .extract()
                .path("photoUrl");
        byte[] storedPngBytes = Base64.getDecoder().decode(storedPngDataUrl.substring("data:image/png;base64,".length()));
        assertTrue(PhotoUrlValidator.matchesMagicBytes("image/png", storedPngBytes));
        assertFalse(new String(storedPngBytes, StandardCharsets.ISO_8859_1).contains("PRIVATE_EXIF_COMMENT_98765"),
                "Chunk tEXt de metadados deve ser removido do PNG");
    }

    // =========================================================================
    // BV-AUD-008: Browser web requests omit session token from JSON body
    // =========================================================================
    @Test
    void webBrowserAuthOmitsTokenFromJsonBodyAndAuthenticatesStrictlyViaHttpOnlyCookie() {
        String email = "web-cookie-only-" + UUID.randomUUID().toString().substring(0, 8) + "@sec.buscavet.test";
        String password = "StrongPassword!2026";

        // Register with X-BuscaVet-Client: web -> cookie set, token null in JSON, Cache-Control: no-store
        Response regRes = given()
                .contentType(ContentType.JSON)
                .header("X-BuscaVet-Client", "web")
                .body(Map.of(
                        "fullName", "Tutor Cookie Only",
                        "email", email,
                        "password", password,
                        "role", "TUTOR",
                        "privacyNoticeAccepted", true
                ))
                .when()
                .post("/api/auth/register")
                .then()
                .statusCode(200)
                .header("Cache-Control", containsString("no-store"))
                .header("Set-Cookie", containsString("HttpOnly"))
                .body("token", nullValue())
                .body("user.email", equalTo(email))
                .extract()
                .response();

        String regCookie = regRes.getCookie("BUSCAVET_SESSION");
        assertTrue(regCookie != null && !regCookie.isBlank());

        // Login with Sec-Fetch-Mode: cors (automatic browser header) -> token null in JSON, valid HttpOnly cookie
        Response loginRes = given()
                .contentType(ContentType.JSON)
                .header("Sec-Fetch-Mode", "cors")
                .body(Map.of("email", email, "password", password, "role", "TUTOR"))
                .when()
                .post("/api/auth/login")
                .then()
                .statusCode(200)
                .header("Cache-Control", containsString("no-store"))
                .header("Set-Cookie", containsString("HttpOnly"))
                .body("token", nullValue())
                .body("user.email", equalTo(email))
                .extract()
                .response();

        String loginCookie = loginRes.getCookie("BUSCAVET_SESSION");
        assertTrue(loginCookie != null && !loginCookie.isBlank());

        // Cookie authenticates /api/auth/me without any Bearer token
        given().cookie("BUSCAVET_SESSION", loginCookie)
                .when().get("/api/auth/me")
                .then().statusCode(200)
                .body("email", equalTo(email));
    }

    // =========================================================================
    // BV-AUD-009: Global HTTP Security Headers & Restrictive CSP
    // =========================================================================
    @Test
    void servesGlobalSecurityHeadersAndStrictScriptCspOnHtmlAndApiResponses() {
        List<String> paths = List.of("/", "/user-home.html", "/vet-home.html", "/api/establishments/status");
        for (String path : paths) {
            Response res = given()
                    .when()
                    .get(path)
                    .then()
                    .statusCode(200)
                    .header("X-Content-Type-Options", equalTo("nosniff"))
                    .header("X-Frame-Options", equalTo("DENY"))
                    .header("Referrer-Policy", equalTo("strict-origin-when-cross-origin"))
                    .header("Permissions-Policy", containsString("geolocation=(self)"))
                    .header("Content-Security-Policy", notNullValue())
                    .extract()
                    .response();

            String csp = res.getHeader("Content-Security-Policy");
            assertTrue(csp.contains("script-src 'self' https://unpkg.com"), "CSP em " + path + " deve restringir script-src");
            assertTrue(csp.contains("frame-ancestors 'none'"), "CSP em " + path + " deve bloquear framing");
            assertTrue(csp.contains("object-src 'none'"), "CSP em " + path + " deve bloquear object-src");
            assertFalse(csp.contains("unsafe-eval"), "CSP nunca deve permitir unsafe-eval");

            // Ensure script-src directive itself does NOT contain unsafe-inline
            String scriptDirective = extractDirective(csp, "script-src");
            assertFalse(scriptDirective.contains("unsafe-inline"),
                    "script-src não pode permitir unsafe-inline em " + path + ": " + scriptDirective);
        }

        // Extracted theme-init.js is served cleanly
        given().when().get("/js/theme-init.js").then().statusCode(200);
    }

    private static Map<String, Object> vetProfilePayload(String suffix, String photoUrl) {
        return Map.ofEntries(
                Map.entry("nome", "Dra. Photo Sec " + suffix),
                Map.entry("crmv", "CRMV-SP P2-" + suffix),
                Map.entry("email", "photo-" + suffix + "@sec.buscavet.test"),
                Map.entry("telefone", "(11) 98888-2222"),
                Map.entry("cidade", "São Paulo"),
                Map.entry("photoUrl", photoUrl),
                Map.entry("especialidades", List.of("Clínica Geral")),
                Map.entry("acceptsInsurance", false),
                Map.entry("insurances", List.of()),
                Map.entry("homeService", false),
                Map.entry("clinicPrice", 150),
                Map.entry("open24Hours", true),
                Map.entry("weeklySchedule", List.of()),
                Map.entry("latitude", -23.5505),
                Map.entry("longitude", -46.6333)
        );
    }

    private static String extractDirective(String csp, String directiveName) {
        for (String part : csp.split(";")) {
            String trimmed = part.trim();
            if (trimmed.startsWith(directiveName)) {
                return trimmed;
            }
        }
        return "";
    }

    private static byte[] createJpegWithSyntheticExif(String exifText) throws Exception {
        BufferedImage img = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(29, 123, 98));
        g.fillRect(0, 0, 8, 8);
        g.dispose();

        ByteArrayOutputStream rawJpeg = new ByteArrayOutputStream();
        ImageIO.write(img, "jpg", rawJpeg);
        byte[] original = rawJpeg.toByteArray();

        // Inject synthetic APP1 (FF E1) segment immediately after SOI (FF D8)
        byte[] payload = exifText.getBytes(StandardCharsets.ISO_8859_1);
        int segmentLen = payload.length + 2;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(original, 0, 2); // SOI: FF D8
        out.write(0xFF);
        out.write(0xE1); // APP1 EXIF marker
        out.write((segmentLen >>> 8) & 0xFF);
        out.write(segmentLen & 0xFF);
        out.write(payload);
        out.write(original, 2, original.length - 2);
        return out.toByteArray();
    }

    private static byte[] createPngWithTextMetadata(String key, String value) throws Exception {
        BufferedImage img = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(29, 123, 98));
        g.fillRect(0, 0, 8, 8);
        g.dispose();

        ByteArrayOutputStream rawPng = new ByteArrayOutputStream();
        ImageIO.write(img, "png", rawPng);
        byte[] original = rawPng.toByteArray();

        // Insert a valid tEXt chunk immediately before the 12-byte IEND chunk at the end
        ByteArrayOutputStream textData = new ByteArrayOutputStream();
        textData.write(key.getBytes(StandardCharsets.ISO_8859_1));
        textData.write(0);
        textData.write(value.getBytes(StandardCharsets.ISO_8859_1));
        byte[] data = textData.toByteArray();

        byte[] type = "tEXt".getBytes(StandardCharsets.US_ASCII);
        CRC32 crc = new CRC32();
        crc.update(type);
        crc.update(data);
        int crcVal = (int) crc.getValue();

        int iendPos = original.length - 12;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(original, 0, iendPos);
        out.write((data.length >>> 24) & 0xFF);
        out.write((data.length >>> 16) & 0xFF);
        out.write((data.length >>> 8) & 0xFF);
        out.write(data.length & 0xFF);
        out.write(type);
        out.write(data);
        out.write((crcVal >>> 24) & 0xFF);
        out.write((crcVal >>> 16) & 0xFF);
        out.write((crcVal >>> 8) & 0xFF);
        out.write(crcVal & 0xFF);
        out.write(original, iendPos, 12);
        return out.toByteArray();
    }
}
