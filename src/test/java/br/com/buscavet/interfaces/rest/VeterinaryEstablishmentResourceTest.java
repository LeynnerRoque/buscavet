package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.service.VeterinaryEstablishmentUpsertService;
import br.com.buscavet.domain.model.enums.EstablishmentType;
import br.com.buscavet.domain.model.templates.VeterinaryEstablishment;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;

@QuarkusTest
class VeterinaryEstablishmentResourceTest {
    @Inject
    VeterinaryEstablishmentUpsertService upsertService;

    @BeforeEach
    void seedRealShapedFixtures() {
        upsertService.upsertBatch(List.of(
                new VeterinaryEstablishment(
                        null, "osm:node/77001", "Hospital Vet 24h Teste", EstablishmentType.HOSPITAL,
                        "Av. Norte-Sul, 100, Campinas - SP", "Campinas", "SP",
                        -22.9058, -47.0610, "(19) 3232-1111", "(19) 99999-1111", "https://hospvet.example",
                        "24/7", true, true, true, true, true, true,
                        List.of("Cardiologia", "Silvestres"), List.of("Emergência", "Cirurgias", "Internação"),
                        "CRMV-SP 77001", "OpenStreetMap (Overpass API)", Instant.now()),
                new VeterinaryEstablishment(
                        null, "osm:node/77002", "Clínica Vet Bairro Teste", EstablishmentType.CLINIC,
                        "Rua Conceição, 50, Campinas - SP", "Campinas", "SP",
                        -22.9100, -47.0640, "(19) 3232-2222", null, null,
                        "Mo-Fr 08:00-18:00", false, false, false, false, false, false,
                        List.of(), List.of(), null, "OpenStreetMap (Overpass API)", Instant.now()),
                new VeterinaryEstablishment(
                        null, "osm:node/77003", "Consultório Vet Distante", EstablishmentType.OFFICE,
                        "Av. Paulista, 1000, São Paulo - SP", "São Paulo", "SP",
                        -23.5614, -46.6559, null, null, null,
                        null, false, false, false, false, false, false,
                        List.of(), List.of(), null, "OpenStreetMap (Overpass API)", Instant.now())
        ));
    }

    @Test
    void findsNearbyWithinDefault2KmRadiusOrderedByDistance() {
        given()
                .queryParam("lat", -22.9056)
                .queryParam("lng", -47.0608)
                .queryParam("autoDiscover", false)
                .when().get("/api/establishments/nearby")
                .then()
                .statusCode(200)
                .body("$", hasSize(2))
                .body("[0].name", equalTo("Hospital Vet 24h Teste"))
                .body("[0].open24Hours", equalTo(true))
                .body("[1].name", equalTo("Clínica Vet Bairro Teste"))
                .body("name", not(hasItem("Consultório Vet Distante")));
    }

    @Test
    void combinesHoursTypeAndCareFilters() {
        given()
                .queryParam("lat", -22.9056)
                .queryParam("lng", -47.0608)
                .queryParam("radiusKm", 10)
                .queryParam("hours", "24h")
                .queryParam("types", "HOSPITAL")
                .queryParam("wildAnimals", true)
                .queryParam("exoticAnimals", true)
                .queryParam("emergency", true)
                .queryParam("surgery", true)
                .queryParam("hospitalization", true)
                .queryParam("autoDiscover", false)
                .when().get("/api/establishments/nearby")
                .then()
                .statusCode(200)
                .body("$", hasSize(1))
                .body("[0].name", equalTo("Hospital Vet 24h Teste"));
    }

    @Test
    void queriesByViewportBoundsAndReturnsDetailsById() {
        Long id = given()
                .queryParam("south", -23.60)
                .queryParam("west", -46.70)
                .queryParam("north", -23.50)
                .queryParam("east", -46.60)
                .queryParam("autoDiscover", false)
                .when().get("/api/establishments/bounds")
                .then()
                .statusCode(200)
                .body("$", hasSize(1))
                .body("[0].name", equalTo("Consultório Vet Distante"))
                .extract().jsonPath().getLong("[0].id");

        given()
                .when().get("/api/establishments/{id}", id)
                .then()
                .statusCode(200)
                .body("name", equalTo("Consultório Vet Distante"))
                .body("dataSource", equalTo("OpenStreetMap (Overpass API)"));
    }

    @Test
    void exposesDatasetStatusAndValidatesBadParams() {
        given()
                .when().get("/api/establishments/status")
                .then()
                .statusCode(200)
                .body("storageMode", equalTo("csv"))
                .body("totalEstablishments", equalTo(3));

        given().when().get("/api/establishments/999999").then().statusCode(404);
        given().queryParam("lat", -22.9).when().get("/api/establishments/nearby").then().statusCode(400);
        given().queryParam("south", -22.0).queryParam("west", -47.0).queryParam("north", -23.0).queryParam("east", -46.0)
                .when().get("/api/establishments/bounds").then().statusCode(400);
    }
}
