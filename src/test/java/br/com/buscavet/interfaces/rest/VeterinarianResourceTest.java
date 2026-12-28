package br.com.buscavet.interfaces.rest;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;

@QuarkusTest
class VeterinarianResourceTest {
    private String registerSessionCookie(String role) {
        String email = role.toLowerCase() + "-" + UUID.randomUUID().toString().substring(0, 8) + "@buscavet.test";
        return given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "fullName", "Usuario " + role,
                        "email", email,
                        "password", "SecurePass!2026",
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
    void createsVeterinarianAndReturnsCreatedResource() {
        String vetCookie = registerSessionCookie("VETERINARIAN");
        Long specialtyId = given()
                .when().get("/api/specialties")
                .then()
                .statusCode(200)
                .body("$", hasSize(greaterThanOrEqualTo(5)))
                .extract().jsonPath().getLong("[0].id");

        Long createdId = given()
                .cookie("BUSCAVET_SESSION", vetCookie)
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
        String vetCookie = registerSessionCookie("VETERINARIAN");
        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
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
                .cookie("BUSCAVET_SESSION", vetCookie)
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
        String vetCookie = registerSessionCookie("VETERINARIAN");
        Long specialtyId = given()
                .when().get("/api/specialties")
                .then()
                .statusCode(200)
                .extract().jsonPath().getLong("[0].id");

        Long createdId = given()
                .cookie("BUSCAVET_SESSION", vetCookie)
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

        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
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
                .cookie("BUSCAVET_SESSION", vetCookie)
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
                .cookie("BUSCAVET_SESSION", vetCookie)
                .when().delete("/api/veterinarians/{id}", createdId)
                .then()
                .statusCode(204);

        given()
                .when().get("/api/veterinarians/{id}", createdId)
                .then()
                .statusCode(404);

        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .when().delete("/api/veterinarians/{id}", createdId)
                .then()
                .statusCode(404);
    }

    @Test
    void blocksAnonymousTutorAndThirdPartyMutationsOnLegacyCrud() {
        String vetACookie = registerSessionCookie("VETERINARIAN");
        String vetBCookie = registerSessionCookie("VETERINARIAN");
        String tutorCookie = registerSessionCookie("TUTOR");
        Long specialtyId = given()
                .when().get("/api/specialties")
                .then()
                .statusCode(200)
                .extract().jsonPath().getLong("[0].id");

        String createBody = """
                {
                  "nome": "Dra. Proprietaria A",
                  "crmv": "CRMV-SP OWN-%s",
                  "email": "own-%s@buscavet.test",
                  "telefone": "(19) 95555-1234",
                  "cidade": "Campinas",
                  "latitude": -22.91,
                  "longitude": -47.06,
                  "especialidades": [%d]
                }
                """.formatted(UUID.randomUUID().toString().substring(0, 6), UUID.randomUUID().toString().substring(0, 6), specialtyId);

        // Anonymous POST/PUT/DELETE blocked with 401
        given().contentType("application/json").body(createBody)
                .when().post("/api/veterinarians")
                .then().statusCode(401);
        given().contentType("application/json").body(createBody)
                .when().put("/api/veterinarians/1")
                .then().statusCode(401);
        given().when().delete("/api/veterinarians/1")
                .then().statusCode(401);

        // Tutor POST/PUT/DELETE blocked with 403
        given().cookie("BUSCAVET_SESSION", tutorCookie).contentType("application/json").body(createBody)
                .when().post("/api/veterinarians")
                .then().statusCode(403);

        // Vet A creates own record
        Long recordId = given()
                .cookie("BUSCAVET_SESSION", vetACookie)
                .contentType("application/json")
                .body(createBody)
                .when().post("/api/veterinarians")
                .then().statusCode(201)
                .extract().jsonPath().getLong("id");

        // Tutor cannot PUT or DELETE Vet A's record
        given().cookie("BUSCAVET_SESSION", tutorCookie).contentType("application/json").body(createBody)
                .when().put("/api/veterinarians/{id}", recordId)
                .then().statusCode(403);
        given().cookie("BUSCAVET_SESSION", tutorCookie)
                .when().delete("/api/veterinarians/{id}", recordId)
                .then().statusCode(403);

        // Vet B cannot PUT or DELETE Vet A's record (even trying to inject spoofed ownerAccountId/id/role in JSON)
        String hijackBody = """
                {
                  "id": %d,
                  "ownerAccountId": 1,
                  "accountId": 1,
                  "role": "ADMIN",
                  "nome": "Nome Adulterado",
                  "crmv": "CRMV-SP HIJACK",
                  "email": "hijack@buscavet.test",
                  "telefone": "(19) 90000-0000",
                  "cidade": "Outra",
                  "latitude": -22.91,
                  "longitude": -47.06,
                  "especialidades": [%d]
                }
                """.formatted(recordId, specialtyId);
        given().cookie("BUSCAVET_SESSION", vetBCookie).contentType("application/json").body(hijackBody)
                .when().put("/api/veterinarians/{id}", recordId)
                .then().statusCode(403);
        given().cookie("BUSCAVET_SESSION", vetBCookie)
                .when().delete("/api/veterinarians/{id}", recordId)
                .then().statusCode(403);

        // Vet B also cannot modify or delete legacy seeded record #1 (unowned legacy row)
        given().cookie("BUSCAVET_SESSION", vetBCookie).contentType("application/json").body(hijackBody)
                .when().put("/api/veterinarians/1")
                .then().statusCode(403);
        given().cookie("BUSCAVET_SESSION", vetBCookie)
                .when().delete("/api/veterinarians/1")
                .then().statusCode(403);

        // Confirm neither Vet A's record nor seeded record #1 was altered!
        given().when().get("/api/veterinarians/{id}", recordId)
                .then().statusCode(200)
                .body("nome", equalTo("Dra. Proprietaria A"))
                .body("cidade", equalTo("Campinas"));
        given().when().get("/api/veterinarians/1")
                .then().statusCode(200)
                .body("nome", equalTo("Dra. Ana Paula Martins"));

        // Clean up Vet A's own record
        given().cookie("BUSCAVET_SESSION", vetACookie)
                .when().delete("/api/veterinarians/{id}", recordId)
                .then().statusCode(204);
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
