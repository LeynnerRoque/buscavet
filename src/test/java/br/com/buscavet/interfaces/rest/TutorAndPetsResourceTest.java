package br.com.buscavet.interfaces.rest;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;

@QuarkusTest
class TutorAndPetsResourceTest {

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@buscavet.test";
    }

    private String registerTutor(String fullName, String email, boolean marketingConsent) {
        return given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "fullName", fullName,
                        "email", email,
                        "password", "TutorPass123",
                        "role", "TUTOR",
                        "phone", "(19) 99999-1111",
                        "city", "Campinas",
                        "privacyNoticeAccepted", true,
                        "marketingConsent", marketingConsent
                ))
                .when()
                .post("/api/auth/register")
                .then()
                .statusCode(200)
                .body("user.primaryRole", equalTo("TUTOR"))
                .body("user.roles", hasItem("TUTOR"))
                .body("user.hasTutorProfile", equalTo(true))
                .body("user.privacyNoticeAcceptedAt", notNullValue())
                .body("user.marketingConsent", equalTo(marketingConsent))
                .extract()
                .path("token");
    }

    private String registerVet(String fullName, String email) {
        return given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "fullName", fullName,
                        "email", email,
                        "password", "VetPass123"
                ))
                .when()
                .post("/api/auth/register")
                .then()
                .statusCode(200)
                .body("user.primaryRole", equalTo("VETERINARIAN"))
                .body("user.roles", hasItem("VETERINARIAN"))
                .extract()
                .path("token");
    }

    @Test
    void rejectsTutorRegistrationWithoutPrivacyNoticeAcceptance() {
        given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "fullName", "Tutor Sem Aceite",
                        "email", uniqueEmail("no-privacy"),
                        "password", "TutorPass123",
                        "role", "TUTOR",
                        "privacyNoticeAccepted", false
                ))
                .when()
                .post("/api/auth/register")
                .then()
                .statusCode(400)
                .body("message", containsString("Privacidade"));
    }

    @Test
    void tutorProfileAndMultiplePetsCrudFlowWorks() {
        String email = uniqueEmail("tutor-crud");
        String token = registerTutor("Mariana Tutora", email, false);

        // Consulta perfil inicial criado no cadastro
        given()
                .cookie("BUSCAVET_SESSION", token)
                .when()
                .get("/api/tutor/me")
                .then()
                .statusCode(200)
                .body("fullName", equalTo("Mariana Tutora"))
                .body("email", equalTo(email))
                .body("city", equalTo("Campinas"))
                .body("marketingConsent", equalTo(false))
                .body("petCount", equalTo(0));

        // Atualiza perfil, foto PNG válida e altera consentimento opcional de marketing separadamente
        String validPng = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==";
        given()
                .cookie("BUSCAVET_SESSION", token)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "fullName", "Mariana Silva",
                        "phone", "(19) 98888-2222",
                        "city", "São Paulo",
                        "photoUrl", validPng,
                        "marketingConsent", true
                ))
                .when()
                .put("/api/tutor/me")
                .then()
                .statusCode(200)
                .body("fullName", equalTo("Mariana Silva"))
                .body("city", equalTo("São Paulo"))
                .body("photoUrl", equalTo(validPng))
                .body("marketingConsent", equalTo(true))
                .body("privacyNoticeAcceptedAt", notNullValue());

        // Cadastra primeiro pet (Cachorro) com campos progressivos opcionais
        Number dogId = given()
                .cookie("BUSCAVET_SESSION", token)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "name", "Thor",
                        "species", "DOG",
                        "breed", "Golden Retriever",
                        "sex", "MALE",
                        "size", "LARGE",
                        "approximateAge", "3 anos",
                        "notes", "Dócil em consultas"
                ))
                .when()
                .post("/api/tutor/me/pets")
                .then()
                .statusCode(201)
                .body("name", equalTo("Thor"))
                .body("species", equalTo("DOG"))
                .body("breed", equalTo("Golden Retriever"))
                .extract()
                .path("id");

        // Cadastra segundo pet (Gato) apenas com dados mínimos rápidos
        Number catId = given()
                .cookie("BUSCAVET_SESSION", token)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "name", "Mel",
                        "species", "CAT"
                ))
                .when()
                .post("/api/tutor/me/pets")
                .then()
                .statusCode(201)
                .body("name", equalTo("Mel"))
                .body("species", equalTo("CAT"))
                .extract()
                .path("id");

        // Lista ambos os pets
        given()
                .cookie("BUSCAVET_SESSION", token)
                .when()
                .get("/api/tutor/me/pets")
                .then()
                .statusCode(200)
                .body("$", hasSize(2));

        // Atualiza dados do gato
        given()
                .cookie("BUSCAVET_SESSION", token)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "name", "Mel",
                        "species", "CAT",
                        "breed", "Sem raça definida",
                        "sex", "FEMALE",
                        "birthDate", "2023-05-10"
                ))
                .when()
                .put("/api/tutor/me/pets/" + catId)
                .then()
                .statusCode(200)
                .body("breed", equalTo("Sem raça definida"))
                .body("sex", equalTo("FEMALE"))
                .body("birthDate", equalTo("2023-05-10"));

        // Consulta individual
        given()
                .cookie("BUSCAVET_SESSION", token)
                .when()
                .get("/api/tutor/me/pets/" + dogId)
                .then()
                .statusCode(200)
                .body("name", equalTo("Thor"));

        // Exclui primeiro pet
        given()
                .cookie("BUSCAVET_SESSION", token)
                .when()
                .delete("/api/tutor/me/pets/" + dogId)
                .then()
                .statusCode(204);

        given()
                .cookie("BUSCAVET_SESSION", token)
                .when()
                .get("/api/tutor/me/pets")
                .then()
                .statusCode(200)
                .body("$", hasSize(1));
    }

    @Test
    void preventsIdorCrossTutorAccessAndEnforcesRoleIsolation() {
        String tutorAToken = registerTutor("Tutor A", uniqueEmail("tutor-a"), false);
        String tutorBToken = registerTutor("Tutor B", uniqueEmail("tutor-b"), false);
        String vetToken = registerVet("Dr. Vet", uniqueEmail("vet-iso"));

        Number tutorAPetId = given()
                .cookie("BUSCAVET_SESSION", tutorAToken)
                .contentType(ContentType.JSON)
                .body(Map.of("name", "Rex Privado", "species", "DOG"))
                .when()
                .post("/api/tutor/me/pets")
                .then()
                .statusCode(201)
                .extract()
                .path("id");

        // Anônimo bloqueado com 401
        given().when().get("/api/tutor/me").then().statusCode(401);
        given().when().get("/api/tutor/me/pets").then().statusCode(401);

        // Tutor B NÃO pode ler, editar ou excluir pet do Tutor A (404 sem vazar existência)
        given().cookie("BUSCAVET_SESSION", tutorBToken)
                .when().get("/api/tutor/me/pets/" + tutorAPetId)
                .then().statusCode(404);

        given().cookie("BUSCAVET_SESSION", tutorBToken)
                .contentType(ContentType.JSON)
                .body(Map.of("name", "Hackeado", "species", "DOG"))
                .when().put("/api/tutor/me/pets/" + tutorAPetId)
                .then().statusCode(404);

        given().cookie("BUSCAVET_SESSION", tutorBToken)
                .when().delete("/api/tutor/me/pets/" + tutorAPetId)
                .then().statusCode(404);

        // Tutor NÃO pode acessar recursos exclusivos do veterinário (403)
        given().cookie("BUSCAVET_SESSION", tutorAToken)
                .when().get("/api/vet-portal/me/profile")
                .then().statusCode(403);

        // Veterinário sem papel TUTOR NÃO pode acessar /api/tutor/me (403)
        given().cookie("BUSCAVET_SESSION", vetToken)
                .when().get("/api/tutor/me")
                .then().statusCode(403);

        // Conta veterinária pode habilitar papel TUTOR sem perder acesso à Vet Home
        given().cookie("BUSCAVET_SESSION", vetToken)
                .contentType(ContentType.JSON)
                .body(Map.of("role", "TUTOR", "privacyNoticeAccepted", true))
                .when().post("/api/auth/roles")
                .then().statusCode(200)
                .body("roles", hasSize(2));

        given().cookie("BUSCAVET_SESSION", vetToken)
                .when().get("/api/tutor/me")
                .then().statusCode(200);
    }

    @Test
    void validatesPetFieldsAndBlocksMaliciousPhotoUploadsAndOidcEmailHijack() {
        String email = uniqueEmail("tutor-sec");
        String token = registerTutor("Tutor Seguro", email, false);

        // Foto SVG no perfil do tutor também é bloqueada (risco de XSS)
        given()
                .cookie("BUSCAVET_SESSION", token)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "fullName", "Tutor Seguro",
                        "photoUrl", "data:image/svg+xml;base64,PHN2Zy8+"
                ))
                .when()
                .put("/api/tutor/me")
                .then()
                .statusCode(400);

        // Foto SVG (risco de XSS) bloqueada
        given()
                .cookie("BUSCAVET_SESSION", token)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "name", "Bolinha",
                        "species", "CAT",
                        "photoUrl", "data:image/svg+xml;base64,PHN2Zy8+"
                ))
                .when()
                .post("/api/tutor/me/pets")
                .then()
                .statusCode(400);

        // URL javascript: bloqueada
        given()
                .cookie("BUSCAVET_SESSION", token)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "name", "Bolinha",
                        "species", "CAT",
                        "photoUrl", "javascript:alert(1)"
                ))
                .when()
                .post("/api/tutor/me/pets")
                .then()
                .statusCode(400);

        // Data de nascimento futura bloqueada
        given()
                .cookie("BUSCAVET_SESSION", token)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "name", "Bolinha",
                        "species", "CAT",
                        "birthDate", LocalDate.now().plusDays(10).toString()
                ))
                .when()
                .post("/api/tutor/me/pets")
                .then()
                .statusCode(400);

        // OIDC Google com mesmo e-mail de conta local EMAIL NÃO pode assumir a conta
        given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "provider", "GOOGLE",
                        "email", email,
                        "fullName", "Atacante Google",
                        "subject", "google-sub-hijack-123",
                        "role", "TUTOR"
                ))
                .when()
                .post("/api/auth/oidc/exchange")
                .then()
                .statusCode(400)
                .body("message", containsString("outro método de acesso"));

        // Conta GOOGLE legada (subject salvo como e-mail) migra de forma segura para o sub real
        String legacyGoogleEmail = uniqueEmail("legacy-google");
        given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "provider", "GOOGLE",
                        "email", legacyGoogleEmail,
                        "fullName", "Vet Google Legado",
                        "subject", legacyGoogleEmail,
                        "role", "VETERINARIAN"
                ))
                .when()
                .post("/api/auth/oidc/exchange")
                .then()
                .statusCode(200);

        given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "provider", "GOOGLE",
                        "email", legacyGoogleEmail,
                        "fullName", "Vet Google Legado",
                        "subject", "109876543210987654321",
                        "role", "VETERINARIAN"
                ))
                .when()
                .post("/api/auth/oidc/exchange")
                .then()
                .statusCode(200);

        // Após migrado para sub real, outro sub continua bloqueado (400)
        given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "provider", "GOOGLE",
                        "email", legacyGoogleEmail,
                        "fullName", "Outro Sub",
                        "subject", "999999999999999999999",
                        "role", "VETERINARIAN"
                ))
                .when()
                .post("/api/auth/oidc/exchange")
                .then()
                .statusCode(400);
    }

    @Test
    void importsGooglePictureForTutorAndVeterinarianAndPreservesCustomPhotoChanges() {
        String googlePic = "https://lh3.googleusercontent.com/a/buscavet-test-avatar=s96-c";
        String customPng = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==";

        // 1. Novo Tutor via Google importa foto automaticamente
        String tutorEmail = uniqueEmail("gmail-tutor");
        String tutorSub = "google-sub-tutor-" + UUID.randomUUID().toString().substring(0, 8);
        String tutorToken = given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "provider", "GOOGLE",
                        "email", tutorEmail,
                        "fullName", "Tutor Gmail",
                        "subject", tutorSub,
                        "role", "TUTOR",
                        "pictureUrl", googlePic
                ))
                .when()
                .post("/api/auth/oidc/exchange")
                .then()
                .statusCode(200)
                .body("user.photoUrl", equalTo(googlePic))
                .body("user.primaryRole", equalTo("TUTOR"))
                .extract()
                .path("token");

        given()
                .cookie("BUSCAVET_SESSION", tutorToken)
                .when()
                .get("/api/tutor/me")
                .then()
                .statusCode(200)
                .body("photoUrl", equalTo(googlePic));

        // Troca manual de foto pelo Tutor é preservada em novos logins Google
        given()
                .cookie("BUSCAVET_SESSION", tutorToken)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "fullName", "Tutor Gmail",
                        "photoUrl", customPng,
                        "marketingConsent", false
                ))
                .when()
                .put("/api/tutor/me")
                .then()
                .statusCode(200)
                .body("photoUrl", equalTo(customPng));

        given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "provider", "GOOGLE",
                        "email", tutorEmail,
                        "fullName", "Tutor Gmail",
                        "subject", tutorSub,
                        "role", "TUTOR",
                        "pictureUrl", googlePic
                ))
                .when()
                .post("/api/auth/oidc/exchange")
                .then()
                .statusCode(200)
                .body("user.photoUrl", equalTo(customPng));

        // 2. Novo Veterinário via Google importa foto automaticamente e pode trocar/validar no perfil
        String vetEmail = uniqueEmail("gmail-vet");
        String vetSub = "google-sub-vet-" + UUID.randomUUID().toString().substring(0, 8);
        String vetToken = given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "provider", "GOOGLE",
                        "email", vetEmail,
                        "fullName", "Dra. Gmail Vet",
                        "subject", vetSub,
                        "role", "VETERINARIAN",
                        "pictureUrl", googlePic
                ))
                .when()
                .post("/api/auth/oidc/exchange")
                .then()
                .statusCode(200)
                .body("user.photoUrl", equalTo(googlePic))
                .body("user.primaryRole", equalTo("VETERINARIAN"))
                .extract()
                .path("token");

        // SVG malicioso no perfil do veterinário é rejeitado (400)
        given()
                .cookie("BUSCAVET_SESSION", vetToken)
                .contentType(ContentType.JSON)
                .body(Map.ofEntries(
                        Map.entry("nome", "Dra. Gmail Vet"),
                        Map.entry("crmv", "CRMV-SP 55111"),
                        Map.entry("email", vetEmail),
                        Map.entry("telefone", "(19) 99999-5511"),
                        Map.entry("cidade", "Campinas"),
                        Map.entry("photoUrl", "data:image/svg+xml;base64,PHN2Zy8+"),
                        Map.entry("acceptsInsurance", false),
                        Map.entry("homeService", true),
                        Map.entry("open24Hours", true),
                        Map.entry("latitude", -22.9056),
                        Map.entry("longitude", -47.0608)
                ))
                .when()
                .put("/api/vet-portal/me/profile")
                .then()
                .statusCode(400);

        // Troca válida da foto do veterinário é salva e retornada no perfil
        given()
                .cookie("BUSCAVET_SESSION", vetToken)
                .contentType(ContentType.JSON)
                .body(Map.ofEntries(
                        Map.entry("nome", "Dra. Gmail Vet"),
                        Map.entry("crmv", "CRMV-SP 55111"),
                        Map.entry("email", vetEmail),
                        Map.entry("telefone", "(19) 99999-5511"),
                        Map.entry("cidade", "Campinas"),
                        Map.entry("photoUrl", customPng),
                        Map.entry("acceptsInsurance", false),
                        Map.entry("homeService", true),
                        Map.entry("open24Hours", true),
                        Map.entry("latitude", -22.9056),
                        Map.entry("longitude", -47.0608)
                ))
                .when()
                .put("/api/vet-portal/me/profile")
                .then()
                .statusCode(200)
                .body("photoUrl", equalTo(customPng));
    }

    @Test
    void blocksLoginWhenRequestedRoleDoesNotMatchAccountRole() {
        String tutorEmail = uniqueEmail("tutor-only");
        String vetEmail = uniqueEmail("vet-only");

        given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "fullName", "Apenas Tutor",
                        "email", tutorEmail,
                        "password", "SenhaForte123!",
                        "role", "TUTOR",
                        "privacyNoticeAccepted", true
                ))
                .when()
                .post("/api/auth/register")
                .then()
                .statusCode(200);

        given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "fullName", "Apenas Veterinario",
                        "email", vetEmail,
                        "password", "SenhaForte123!",
                        "role", "VETERINARIAN"
                ))
                .when()
                .post("/api/auth/register")
                .then()
                .statusCode(200);

        // Login sem informar role deve falhar com 400 (evita bypass por cliente desatualizado)
        given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "email", tutorEmail,
                        "password", "SenhaForte123!"
                ))
                .when()
                .post("/api/auth/login")
                .then()
                .statusCode(400);

        // Tutor-only account trying to login on Veterinarian tab -> 403 Forbidden (no session cookie!)
        given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "email", tutorEmail,
                        "password", "SenhaForte123!",
                        "role", "VETERINARIAN"
                ))
                .when()
                .post("/api/auth/login")
                .then()
                .statusCode(403)
                .header("Set-Cookie", org.hamcrest.Matchers.nullValue())
                .body("message", containsString("Tutor"));

        // Vet-only account trying to login on Tutor tab -> 403 Forbidden
        given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "email", vetEmail,
                        "password", "SenhaForte123!",
                        "role", "TUTOR"
                ))
                .when()
                .post("/api/auth/login")
                .then()
                .statusCode(403)
                .body("message", containsString("Veterinário"));

        // Matching role logins succeed (200)
        given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "email", tutorEmail,
                        "password", "SenhaForte123!",
                        "role", "TUTOR"
                ))
                .when()
                .post("/api/auth/login")
                .then()
                .statusCode(200);
    }
}
