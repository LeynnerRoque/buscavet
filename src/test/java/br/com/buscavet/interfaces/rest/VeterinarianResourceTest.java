package br.com.buscavet.interfaces.rest;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;

@QuarkusTest
class VeterinarianResourceTest {

    private record AuthSession(String sessionCookie, String csrfToken) {
    }

    private AuthSession registerTestVet(String prefix) {
        String email = prefix + "+" + UUID.randomUUID().toString().substring(0, 8) + "@buscavet.test";
        Response res = given()
                .contentType("application/json")
                .body("""
                        {
                          "fullName": "Dra. Teste Auth",
                          "email": "%s",
                          "password": "StrongTestPassword!2026"
                        }
                        """.formatted(email))
                .when().post("/api/auth/register")
                .then()
                .statusCode(201)
                .extract().response();
        return new AuthSession(
                res.getCookie(AuthResource.SESSION_COOKIE_NAME),
                res.getCookie(AuthResource.CSRF_COOKIE_NAME)
        );
    }

    @Test
    void listsSeededVeterinarians() {
        given()
                .when().get("/api/veterinarians")
                .then()
                .statusCode(200)
                .body("$", hasSize(greaterThanOrEqualTo(5)))
                .body("[0].nome", notNullValue())
                .body("[0].latitude", notNullValue());
    }

    @Test
    void returnsVeterinarianDetails() {
        given()
                .when().get("/api/veterinarians/1")
                .then()
                .statusCode(200)
                .body("nome", equalTo("Dra. Ana Paula Martins"))
                .body("crmv", equalTo("CRMV-SP 12345"))
                .body("especialidades", hasSize(2))
                .body("telefone", notNullValue())
                .body("email", notNullValue());
    }

    @Test
    void filtersByRadiusAndRejectsIncompleteCoordinates() {
        given()
                .queryParam("lat", -22.9056)
                .queryParam("lng", -47.0608)
                .queryParam("radiusKm", 1)
                .when().get("/api/veterinarians")
                .then()
                .statusCode(200)
                .body("$", hasSize(1));

        given()
                .queryParam("lat", -22.9056)
                .when().get("/api/veterinarians")
                .then()
                .statusCode(400);

        given()
                .queryParam("lat", "NaN")
                .queryParam("lng", -47.0608)
                .when().get("/api/veterinarians")
                .then()
                .statusCode(400);
    }

    @Test
    void returnsNotFoundForUnknownVeterinarian() {
        given()
                .when().get("/api/veterinarians/999")
                .then()
                .statusCode(404);
    }

    @Test
    void rejectsAnonymousAndCrossUserMutations() {
        given()
                .contentType("application/json")
                .body("""
                        {
                          "nome": "Anônimo",
                          "crmv": "CRMV-SP ANON-001",
                          "email": "anon@buscavet.test",
                          "cidade": "Campinas",
                          "latitude": -22.9,
                          "longitude": -47.0,
                          "especialidades": [1]
                        }
                        """)
                .when().post("/api/veterinarians")
                .then()
                .statusCode(401);

        given()
                .when().delete("/api/veterinarians/1")
                .then()
                .statusCode(401);

        AuthSession otherUser = registerTestVet("other-vet");
        given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, otherUser.sessionCookie())
                .cookie(AuthResource.CSRF_COOKIE_NAME, otherUser.csrfToken())
                .header("X-CSRF-Token", otherUser.csrfToken())
                .when().delete("/api/veterinarians/1")
                .then()
                .statusCode(403);
    }

    @Test
    void createsVeterinarianAndReturnsCreatedResource() {
        AuthSession session = registerTestVet("create-vet");
        Long specialtyId = given()
                .when().get("/api/specialties")
                .then()
                .statusCode(200)
                .body("$", hasSize(greaterThanOrEqualTo(5)))
                .extract().jsonPath().getLong("[0].id");

        Long createdId = given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, session.sessionCookie())
                .cookie(AuthResource.CSRF_COOKIE_NAME, session.csrfToken())
                .header("X-CSRF-Token", session.csrfToken())
                .contentType("application/json")
                .body("""
                        {
                          "nome": "Dra. Teste Cadastro",
                          "crmv": "CRMV-SP TEST-001",
                          "email": "teste.cadastro@buscavet.com.br",
                          "telefone": "(19) 98888-0000",
                          "cidade": "Campinas",
                          "latitude": -22.9056,
                          "longitude": -47.0608,
                          "especialidades": [%d]
                        }
                        """.formatted(specialtyId))
                .when().post("/api/veterinarians")
                .then()
                .statusCode(201)
                .header("Location", notNullValue())
                .body("id", notNullValue())
                .body("nome", equalTo("Dra. Teste Cadastro"))
                .body("telefone", equalTo("(19) 98888-0000"))
                .body("especialidades", hasSize(1))
                .extract().jsonPath().getLong("id");

        given()
                .when().get("/api/veterinarians/{id}", createdId)
                .then()
                .statusCode(200)
                .body("nome", equalTo("Dra. Teste Cadastro"));
    }

    @Test
    void rejectsDuplicateAndInvalidVeterinarianData() {
        AuthSession session = registerTestVet("dup-vet");

        given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, session.sessionCookie())
                .cookie(AuthResource.CSRF_COOKIE_NAME, session.csrfToken())
                .header("X-CSRF-Token", session.csrfToken())
                .contentType("application/json")
                .body("""
                        {
                          "nome": "Duplicado",
                          "crmv": "CRMV-SP 12345",
                          "email": "outro@buscavet.com.br",
                          "cidade": "Campinas",
                          "latitude": -22.9,
                          "longitude": -47.0,
                          "especialidades": [1]
                        }
                        """)
                .when().post("/api/veterinarians")
                .then()
                .statusCode(409);

        given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, session.sessionCookie())
                .cookie(AuthResource.CSRF_COOKIE_NAME, session.csrfToken())
                .header("X-CSRF-Token", session.csrfToken())
                .contentType("application/json")
                .body("""
                        {
                          "nome": "",
                          "crmv": "CRMV-SP TEST-002",
                          "email": "invalido",
                          "cidade": "Campinas",
                          "latitude": -22.9,
                          "longitude": -47.0,
                          "especialidades": [1]
                        }
                        """)
                .when().post("/api/veterinarians")
                .then()
                .statusCode(400);
    }

    @Test
    void updatesAndDeletesVeterinarian() {
        AuthSession owner = registerTestVet("upd-owner");
        AuthSession intruder = registerTestVet("upd-intruder");
        Long specialtyId = given()
                .when().get("/api/specialties")
                .then()
                .statusCode(200)
                .extract().jsonPath().getLong("[0].id");

        Long createdId = given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, owner.sessionCookie())
                .cookie(AuthResource.CSRF_COOKIE_NAME, owner.csrfToken())
                .header("X-CSRF-Token", owner.csrfToken())
                .contentType("application/json")
                .body("""
                        {
                          "nome": "Dr. Atualizar",
                          "crmv": "CRMV-SP TEST-UPD",
                          "email": "atualizar@buscavet.com.br",
                          "telefone": "(19) 97777-0000",
                          "cidade": "Campinas",
                          "latitude": -22.91,
                          "longitude": -47.06,
                          "especialidades": [%d]
                        }
                        """.formatted(specialtyId))
                .when().post("/api/veterinarians")
                .then()
                .statusCode(201)
                .extract().jsonPath().getLong("id");

        // Terceiro não pode alterar nem excluir registro de outro usuário (BV-SEC-004)
        given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, intruder.sessionCookie())
                .cookie(AuthResource.CSRF_COOKIE_NAME, intruder.csrfToken())
                .header("X-CSRF-Token", intruder.csrfToken())
                .contentType("application/json")
                .body("""
                        {
                          "nome": "Dr. Sequestrado",
                          "crmv": "CRMV-SP TEST-UPD",
                          "email": "intruder@buscavet.test",
                          "cidade": "Campinas",
                          "latitude": -22.91,
                          "longitude": -47.06,
                          "especialidades": [%d]
                        }
                        """.formatted(specialtyId))
                .when().put("/api/veterinarians/{id}", createdId)
                .then()
                .statusCode(403);

        given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, intruder.sessionCookie())
                .cookie(AuthResource.CSRF_COOKIE_NAME, intruder.csrfToken())
                .header("X-CSRF-Token", intruder.csrfToken())
                .when().delete("/api/veterinarians/{id}", createdId)
                .then()
                .statusCode(403);

        given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, owner.sessionCookie())
                .cookie(AuthResource.CSRF_COOKIE_NAME, owner.csrfToken())
                .header("X-CSRF-Token", owner.csrfToken())
                .contentType("application/json")
                .body("""
                        {
                          "nome": "Dr. Atualizado",
                          "crmv": "CRMV-SP TEST-UPD",
                          "email": "atualizar@buscavet.com.br",
                          "telefone": "(19) 96666-1111",
                          "cidade": "São Paulo",
                          "latitude": -23.55,
                          "longitude": -46.63,
                          "especialidades": [%d]
                        }
                        """.formatted(specialtyId))
                .when().put("/api/veterinarians/{id}", createdId)
                .then()
                .statusCode(200)
                .body("nome", equalTo("Dr. Atualizado"))
                .body("cidade", equalTo("São Paulo"))
                .body("telefone", equalTo("(19) 96666-1111"));

        given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, owner.sessionCookie())
                .cookie(AuthResource.CSRF_COOKIE_NAME, owner.csrfToken())
                .header("X-CSRF-Token", owner.csrfToken())
                .contentType("application/json")
                .body("""
                        {
                          "nome": "Inexistente",
                          "crmv": "CRMV-SP TEST-MISS",
                          "email": "miss@buscavet.com.br",
                          "cidade": "Campinas",
                          "latitude": -22.9,
                          "longitude": -47.0,
                          "especialidades": [%d]
                        }
                        """.formatted(specialtyId))
                .when().put("/api/veterinarians/{id}", 99999)
                .then()
                .statusCode(404);

        given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, owner.sessionCookie())
                .cookie(AuthResource.CSRF_COOKIE_NAME, owner.csrfToken())
                .header("X-CSRF-Token", owner.csrfToken())
                .when().delete("/api/veterinarians/{id}", createdId)
                .then()
                .statusCode(204);

        given()
                .when().get("/api/veterinarians/{id}", createdId)
                .then()
                .statusCode(404);

        given()
                .cookie(AuthResource.SESSION_COOKIE_NAME, owner.sessionCookie())
                .cookie(AuthResource.CSRF_COOKIE_NAME, owner.csrfToken())
                .header("X-CSRF-Token", owner.csrfToken())
                .when().delete("/api/veterinarians/{id}", createdId)
                .then()
                .statusCode(404);
    }

    @Test
    void geocodingApiValidatesSearchQueryBeforeCallingProvider() {
        given()
                .queryParam("q", "   ")
                .when().get("/api/geocoding/search")
                .then()
                .statusCode(400)
                .body("message", equalTo("Search query is required"));

        given()
                .queryParam("q", "a".repeat(201))
                .when().get("/api/geocoding/search")
                .then()
                .statusCode(400)
                .body("message", equalTo("Search query must contain at most 200 characters"));
    }
}
