package br.com.buscavet.interfaces.rest;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@QuarkusTest
class PricingSpecialtiesAndAdjustmentsTest {

    private String uniqueEmail(String prefix) {
        return prefix + "+" + UUID.randomUUID().toString().substring(0, 8) + "@buscavet.test";
    }

    private String registerAndGetCookie(String fullName, String email, String role) {
        Response res = given()
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "fullName", fullName,
                        "email", email,
                        "password", "SenhaForte123!",
                        "role", role,
                        "privacyNoticeAccepted", true,
                        "marketingConsent", false
                ))
                .when()
                .post("/api/auth/register")
                .then()
                .statusCode(200)
                .extract()
                .response();
        return res.getCookie("BUSCAVET_SESSION");
    }

    private Response upsertVetProfile(
            String vetCookie,
            String name,
            String crmv,
            List<String> specialties,
            boolean homeService,
            Double clinicPrice,
            Double homeVisitPrice) {
        var payload = new java.util.HashMap<String, Object>();
        payload.put("nome", name);
        payload.put("crmv", crmv);
        payload.put("email", uniqueEmail("vetprofile"));
        payload.put("telefone", "(11) 98888-1234");
        payload.put("cidade", "São Paulo");
        payload.put("especialidades", specialties);
        payload.put("acceptsInsurance", false);
        payload.put("insurances", List.of());
        payload.put("homeService", homeService);
        if (clinicPrice != null) payload.put("clinicPrice", clinicPrice);
        if (homeVisitPrice != null) payload.put("homeVisitPrice", homeVisitPrice);
        payload.put("open24Hours", true);
        payload.put("weeklySchedule", List.of());
        payload.put("latitude", -23.55052);
        payload.put("longitude", -46.63331);

        return given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(payload)
                .when()
                .put("/api/vet-portal/me/profile");
    }

    @Test
    void freeTextSpecialtiesCrudValidationPublicExposureAndTutorSelection() {
        String vetCookie = registerAndGetCookie("Dra. Fernanda Especialista", uniqueEmail("vet-spec"), "VETERINARIAN");
        String tutorCookie = registerAndGetCookie("Bruno Tutor", uniqueEmail("tutor-spec"), "TUTOR");

        // Rejects case-insensitive duplicate specialties
        upsertVetProfile(vetCookie, "Dra. Fernanda", "CRMV-SP 77101",
                List.of("Cardiologia Felina", "cardiologia felina"), false, 150.0, null)
                .then()
                .statusCode(400);

        // Rejects blank specialty
        upsertVetProfile(vetCookie, "Dra. Fernanda", "CRMV-SP 77101",
                List.of("Cardiologia Felina", "   "), false, 150.0, null)
                .then()
                .statusCode(400);

        // Rejects specialty exceeding 80 chars
        upsertVetProfile(vetCookie, "Dra. Fernanda", "CRMV-SP 77101",
                List.of("A".repeat(81)), false, 150.0, null)
                .then()
                .statusCode(400);

        // Saves multiple custom free-text specialties
        Long vetProfileId = ((Number) upsertVetProfile(vetCookie, "Dra. Fernanda", "CRMV-SP 77101",
                List.of("Cardiologia Felina", "Acupuntura Veterinária", "Medicina Preventiva"), true, 150.0, 210.0)
                .then()
                .statusCode(200)
                .body("especialidades", hasSize(3))
                .body("especialidades", hasItem("Cardiologia Felina"))
                .body("especialidades", hasItem("Acupuntura Veterinária"))
                .extract()
                .path("id")).longValue();

        // Edits and removes specialties
        upsertVetProfile(vetCookie, "Dra. Fernanda", "CRMV-SP 77101",
                List.of("Cardiologia Felina Avançada", "Acupuntura Veterinária"), true, 150.0, 210.0)
                .then()
                .statusCode(200)
                .body("especialidades", hasSize(2))
                .body("especialidades", hasItem("Cardiologia Felina Avançada"));

        // Public profile displays updated free-text specialties and modality prices
        given()
                .when()
                .get("/api/vet-portal/public/profiles/" + vetProfileId)
                .then()
                .statusCode(200)
                .body("especialidades", hasSize(2))
                .body("especialidades", hasItem("Cardiologia Felina Avançada"))
                .body("clinicPrice", equalTo(150.0f))
                .body("homeVisitPrice", equalTo(210.0f));

        // Tutor selects custom specialty when creating appointment
        given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "vetProfileId", vetProfileId,
                        "petName", "Luna",
                        "petSpecies", "CAT",
                        "specialty", "Cardiologia Felina Avançada",
                        "modality", "CLINIC",
                        "urgency", "IMMEDIATE",
                        "reason", "Avaliação cardiológica preventiva"
                ))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(201)
                .body("request.specialty", equalTo("Cardiologia Felina Avançada"))
                .body("request.originalPrice", equalTo(150.0f));
    }

    @Test
    void modalityPricingValidationSnapshotImmutabilityAndUnconfiguredModalityBlocking() {
        String vetCookie = registerAndGetCookie("Dr. Ricardo Precos", uniqueEmail("vet-price"), "VETERINARIAN");
        String tutorCookie = registerAndGetCookie("Marina Tutora", uniqueEmail("tutor-price"), "TUTOR");

        // Rejects zero or negative prices
        upsertVetProfile(vetCookie, "Dr. Ricardo", "CRMV-SP 77202",
                List.of("Clínica Geral"), true, 0.0, 200.0)
                .then()
                .statusCode(400);
        upsertVetProfile(vetCookie, "Dr. Ricardo", "CRMV-SP 77202",
                List.of("Clínica Geral"), true, 150.0, -50.0)
                .then()
                .statusCode(400);

        // Vet enables HOME_VISIT without configuring homeVisitPrice -> clinic works, home visit is blocked!
        Long vetProfileId = ((Number) upsertVetProfile(vetCookie, "Dr. Ricardo", "CRMV-SP 77202",
                List.of("Clínica Geral"), true, 150.0, null)
                .then()
                .statusCode(200)
                .body("clinicPrice", equalTo(150.0f))
                .body("homeVisitPrice", nullValue())
                .extract()
                .path("id")).longValue();

        // Requesting HOME_VISIT without configured price fails (never uses fictitious default price)
        given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "vetProfileId", vetProfileId,
                        "petName", "Bob",
                        "petSpecies", "DOG",
                        "specialty", "Clínica Geral",
                        "modality", "HOME_VISIT",
                        "urgency", "IMMEDIATE",
                        "reason", "Consulta em casa",
                        "serviceAddress", "Av. Paulista, 1000 - São Paulo"
                ))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(400);

        // Configure both prices (Clinic 150, Home Visit 200)
        upsertVetProfile(vetCookie, "Dr. Ricardo", "CRMV-SP 77202",
                List.of("Clínica Geral"), true, 150.0, 200.0)
                .then()
                .statusCode(200)
                .body("clinicPrice", equalTo(150.0f))
                .body("homeVisitPrice", equalTo(200.0f));

        // Create clinic and home visit requests -> snapshot contracted prices
        long clinicReqId = ((Number) given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "vetProfileId", vetProfileId,
                        "petName", "Bob",
                        "petSpecies", "DOG",
                        "specialty", "Clínica Geral",
                        "modality", "CLINIC",
                        "urgency", "IMMEDIATE",
                        "reason", "Check-up anual"
                ))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(201)
                .body("request.originalPrice", equalTo(150.0f))
                .body("request.currentApprovedTotal", equalTo(150.0f))
                .body("request.finalPrice", nullValue())
                .extract()
                .path("request.id")).longValue();

        long homeReqId = ((Number) given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "vetProfileId", vetProfileId,
                        "petName", "Bob",
                        "petSpecies", "DOG",
                        "specialty", "Clínica Geral",
                        "modality", "HOME_VISIT",
                        "urgency", "IMMEDIATE",
                        "reason", "Vacinação em casa",
                        "serviceAddress", "Av. Paulista, 1000 - São Paulo"
                ))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(201)
                .body("request.originalPrice", equalTo(200.0f))
                .body("request.currentApprovedTotal", equalTo(200.0f))
                .extract()
                .path("request.id")).longValue();

        // Vet later raises profile prices to 300 / 450 -> existing requests MUST keep 150 / 200!
        upsertVetProfile(vetCookie, "Dr. Ricardo", "CRMV-SP 77202",
                List.of("Clínica Geral"), true, 300.0, 450.0)
                .then()
                .statusCode(200)
                .body("clinicPrice", equalTo(300.0f))
                .body("homeVisitPrice", equalTo(450.0f));

        given().cookie("BUSCAVET_SESSION", tutorCookie)
                .when().get("/api/service-requests/" + clinicReqId)
                .then().statusCode(200)
                .body("request.originalPrice", equalTo(150.0f))
                .body("request.currentApprovedTotal", equalTo(150.0f));

        given().cookie("BUSCAVET_SESSION", tutorCookie)
                .when().get("/api/service-requests/" + homeReqId)
                .then().statusCode(200)
                .body("request.originalPrice", equalTo(200.0f))
                .body("request.currentApprovedTotal", equalTo(200.0f));
    }

    @Test
    void fullPriceAdjustmentWorkflowBlockingCompletionImmutableClosingSecurityAndNotifications() {
        String vetCookie = registerAndGetCookie("Dra. Ana Financeiro", uniqueEmail("vet-adj"), "VETERINARIAN");
        String tutorCookie = registerAndGetCookie("Carlos Tutor", uniqueEmail("tutor-adj"), "TUTOR");
        String outsiderTutorCookie = registerAndGetCookie("Outro Tutor", uniqueEmail("outsider-tutor"), "TUTOR");
        String outsiderVetCookie = registerAndGetCookie("Outro Vet", uniqueEmail("outsider-vet"), "VETERINARIAN");

        Long vetProfileId = ((Number) upsertVetProfile(vetCookie, "Dra. Ana", "CRMV-SP 77303",
                List.of("Clínica Geral"), false, 150.0, null)
                .then()
                .statusCode(200)
                .extract()
                .path("id")).longValue();

        long reqId = ((Number) given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "vetProfileId", vetProfileId,
                        "petName", "Rex",
                        "petSpecies", "DOG",
                        "specialty", "Clínica Geral",
                        "modality", "CLINIC",
                        "urgency", "IMMEDIATE",
                        "reason", "Avaliação dermatológica"
                ))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(201)
                .body("request.originalPrice", equalTo(150.0f))
                .extract()
                .path("request.id")).longValue();

        // Cannot request adjustment while PENDING (409)
        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("amount", 80.0, "description", "Procedimento", "justification", "Necessidade clínica"))
                .when()
                .post("/api/service-requests/" + reqId + "/price-adjustments")
                .then()
                .statusCode(409);

        // Accept & Start care (client-supplied estimatedValue in accept is ignored; base remains 150.00)
        given().cookie("BUSCAVET_SESSION", vetCookie).contentType(ContentType.JSON)
                .body(Map.of("estimatedValue", 999.0))
                .when().patch("/api/service-requests/" + reqId + "/accept")
                .then().statusCode(200)
                .body("request.originalPrice", equalTo(150.0f))
                .body("request.currentApprovedTotal", equalTo(150.0f));

        given().cookie("BUSCAVET_SESSION", vetCookie).contentType(ContentType.JSON)
                .body(Map.of())
                .when().patch("/api/service-requests/" + reqId + "/start")
                .then().statusCode(200);

        // Validation: invalid amount or missing description/justification rejected (400)
        given().cookie("BUSCAVET_SESSION", vetCookie).contentType(ContentType.JSON)
                .body(Map.of("amount", 0, "description", "Procedimento", "justification", "Justificativa válida"))
                .when().post("/api/service-requests/" + reqId + "/price-adjustments").then().statusCode(400);
        given().cookie("BUSCAVET_SESSION", vetCookie).contentType(ContentType.JSON)
                .body(Map.of("amount", 50.0, "description", "", "justification", "Justificativa válida"))
                .when().post("/api/service-requests/" + reqId + "/price-adjustments").then().statusCode(400);
        given().cookie("BUSCAVET_SESSION", vetCookie).contentType(ContentType.JSON)
                .body(Map.of("amount", 50.0, "description", "Descrição válida", "justification", "  "))
                .when().post("/api/service-requests/" + reqId + "/price-adjustments").then().statusCode(400);

        // Security: tutor and outsider vet cannot request adjustment (403)
        given().cookie("BUSCAVET_SESSION", tutorCookie).contentType(ContentType.JSON)
                .body(Map.of("amount", 80.0, "description", "Tentativa tutor", "justification", "Inválida"))
                .when().post("/api/service-requests/" + reqId + "/price-adjustments").then().statusCode(403);
        given().cookie("BUSCAVET_SESSION", outsiderVetCookie).contentType(ContentType.JSON)
                .body(Map.of("amount", 80.0, "description", "Tentativa intruso", "justification", "Inválida"))
                .when().post("/api/service-requests/" + reqId + "/price-adjustments").then().statusCode(403);

        // 1. Vet requests Adjustment #1 (+80.00)
        long adj1Id = ((Number) given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "amount", 80.00,
                        "description", "Procedimento complementar identificado na avaliação clínica",
                        "justification", "Necessidade de intervenção adicional após análise das condições do animal"
                ))
                .when()
                .post("/api/service-requests/" + reqId + "/price-adjustments")
                .then()
                .statusCode(201)
                .body("status", equalTo("PENDING"))
                .body("amount", equalTo(80.0f))
                .body("currentApprovedTotal", equalTo(150.0f))
                .extract()
                .path("id")).longValue();

        // 2. Vet requests Adjustment #2 (+30.00) and Adjustment #3 (+40.00) -> multiple independent adjustments
        long adj2Id = ((Number) given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "amount", 30.00,
                        "description", "Material adicional de curativo estéril",
                        "justification", "Lesão exigiu curativo especial não contemplado na consulta base"
                ))
                .when()
                .post("/api/service-requests/" + reqId + "/price-adjustments")
                .then()
                .statusCode(201)
                .extract()
                .path("id")).longValue();

        long adj3Id = ((Number) given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "amount", 40.00,
                        "description", "Medicamento adicional opcional",
                        "justification", "Aplicação complementar sugerida durante a consulta"
                ))
                .when()
                .post("/api/service-requests/" + reqId + "/price-adjustments")
                .then()
                .statusCode(201)
                .extract()
                .path("id")).longValue();

        // Tutor received PRICE_ADJUSTMENT_REQUESTED notification; outsider cannot list adjustments (403)
        given().cookie("BUSCAVET_SESSION", outsiderTutorCookie)
                .when().get("/api/service-requests/" + reqId + "/price-adjustments").then().statusCode(403);

        given().cookie("BUSCAVET_SESSION", tutorCookie)
                .when().get("/api/notifications")
                .then().statusCode(200)
                .body("items.type", hasItem("PRICE_ADJUSTMENT_REQUESTED"));

        // While all 3 are PENDING: approved total stays 150.00, pending total is 150.00, pendingCount is 3
        given().cookie("BUSCAVET_SESSION", tutorCookie)
                .when().get("/api/service-requests/" + reqId + "/price-adjustments")
                .then().statusCode(200)
                .body("originalPrice", equalTo(150.0f))
                .body("approvedAdjustmentsTotal", equalTo(0.0f))
                .body("pendingAdjustmentsTotal", equalTo(150.0f))
                .body("currentApprovedTotal", equalTo(150.0f))
                .body("pendingCount", equalTo(3))
                .body("items", hasSize(3));

        // Security: vet and outsider tutor cannot approve or reject (403)
        given().cookie("BUSCAVET_SESSION", vetCookie)
                .when().patch("/api/service-requests/" + reqId + "/price-adjustments/" + adj1Id + "/approve").then().statusCode(403);
        given().cookie("BUSCAVET_SESSION", outsiderTutorCookie)
                .when().patch("/api/service-requests/" + reqId + "/price-adjustments/" + adj1Id + "/approve").then().statusCode(403);
        given().cookie("BUSCAVET_SESSION", outsiderTutorCookie)
                .when().patch("/api/service-requests/" + reqId + "/price-adjustments/" + adj1Id + "/reject").then().statusCode(403);

        // Tutor approves Adjustment #1 (+80) -> approved total becomes 230.00
        given().cookie("BUSCAVET_SESSION", tutorCookie)
                .when().patch("/api/service-requests/" + reqId + "/price-adjustments/" + adj1Id + "/approve")
                .then().statusCode(200)
                .body("status", equalTo("APPROVED"))
                .body("respondedAt", notNullValue())
                .body("respondedByAccountId", notNullValue())
                .body("currentApprovedTotal", equalTo(230.0f));

        // Duplicate decision on adj1 blocked (409)
        given().cookie("BUSCAVET_SESSION", tutorCookie)
                .when().patch("/api/service-requests/" + reqId + "/price-adjustments/" + adj1Id + "/approve").then().statusCode(409);
        given().cookie("BUSCAVET_SESSION", tutorCookie)
                .when().patch("/api/service-requests/" + reqId + "/price-adjustments/" + adj1Id + "/reject").then().statusCode(409);

        // Tutor rejects Adjustment #3 (+40) -> total stays 230.00, description & amount preserved
        given().cookie("BUSCAVET_SESSION", tutorCookie)
                .when().patch("/api/service-requests/" + reqId + "/price-adjustments/" + adj3Id + "/reject")
                .then().statusCode(200)
                .body("status", equalTo("REJECTED"))
                .body("amount", equalTo(40.0f))
                .body("description", equalTo("Medicamento adicional opcional"))
                .body("currentApprovedTotal", equalTo(230.0f));

        // Adjustment #2 (+30) is still PENDING -> completion MUST be blocked with 409 Conflict!
        given().cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("note", "Tentando concluir com pendência"))
                .when().patch("/api/service-requests/" + reqId + "/complete")
                .then().statusCode(409);

        // Vet notifications contain APPROVED, REJECTED, and CARE_COMPLETION_BLOCKED
        given().cookie("BUSCAVET_SESSION", vetCookie)
                .when().get("/api/notifications")
                .then().statusCode(200)
                .body("items.type", hasItem("PRICE_ADJUSTMENT_APPROVED"))
                .body("items.type", hasItem("PRICE_ADJUSTMENT_REJECTED"))
                .body("items.type", hasItem("CARE_COMPLETION_BLOCKED"));

        // Tutor approves Adjustment #2 (+30) -> approved total becomes 260.00, pendingCount = 0
        given().cookie("BUSCAVET_SESSION", tutorCookie)
                .when().patch("/api/service-requests/" + reqId + "/price-adjustments/" + adj2Id + "/approve")
                .then().statusCode(200)
                .body("status", equalTo("APPROVED"))
                .body("currentApprovedTotal", equalTo(260.0f));

        // Vet completes care (sending fake estimatedValue=9999 MUST be ignored; backend computes 150 + 80 + 30 = 260.00)
        given().cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("estimatedValue", 9999.0, "note", "Finalizado com sucesso"))
                .when().patch("/api/service-requests/" + reqId + "/complete")
                .then().statusCode(200)
                .body("request.status", equalTo("COMPLETED"))
                .body("request.originalPrice", equalTo(150.0f))
                .body("request.approvedAdjustmentsTotal", equalTo(110.0f))
                .body("request.currentApprovedTotal", equalTo(260.0f))
                .body("request.finalPrice", equalTo(260.0f))
                .body("request.pendingAdjustmentsCount", equalTo(0))
                .body("priceAdjustments", hasSize(3))
                .body("events[-1].note", containsString("260,00"));

        // After COMPLETED: cannot request new adjustment (409) and cannot alter decided adjustments (409)
        given().cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("amount", 25.0, "description", "Acréscimo tardio", "justification", "Após encerramento"))
                .when().post("/api/service-requests/" + reqId + "/price-adjustments")
                .then().statusCode(409);

        given().cookie("BUSCAVET_SESSION", tutorCookie)
                .when().patch("/api/service-requests/" + reqId + "/price-adjustments/" + adj2Id + "/reject")
                .then().statusCode(409);

        // Financial history remains accessible and immutable for both Tutor and Vet
        given().cookie("BUSCAVET_SESSION", tutorCookie)
                .when().get("/api/service-requests/" + reqId)
                .then().statusCode(200)
                .body("request.finalPrice", equalTo(260.0f))
                .body("priceAdjustments", hasSize(3));
    }

    @Test
    void concurrentDecisionOnSameAdjustmentAllowsOnlyOneWinner() throws Exception {
        String vetCookie = registerAndGetCookie("Dr. Concorrencia", uniqueEmail("vet-conc"), "VETERINARIAN");
        String tutorCookie = registerAndGetCookie("Tutor Concorrencia", uniqueEmail("tutor-conc"), "TUTOR");

        Long vetProfileId = ((Number) upsertVetProfile(vetCookie, "Dr. Concorrencia", "CRMV-SP 77404",
                List.of("Clínica Geral"), false, 180.0, null)
                .then().statusCode(200).extract().path("id")).longValue();

        long reqId = ((Number) given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "vetProfileId", vetProfileId,
                        "petName", "Max",
                        "petSpecies", "DOG",
                        "specialty", "Clínica Geral",
                        "modality", "CLINIC",
                        "urgency", "IMMEDIATE",
                        "reason", "Teste de concorrência"
                ))
                .when().post("/api/service-requests")
                .then().statusCode(201).extract().path("request.id")).longValue();

        given().cookie("BUSCAVET_SESSION", vetCookie).contentType(ContentType.JSON)
                .body(Map.of()).when().patch("/api/service-requests/" + reqId + "/accept").then().statusCode(200);

        long adjId = ((Number) given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("amount", 55.0, "description", "Exame rápido", "justification", "Verificação adicional"))
                .when().post("/api/service-requests/" + reqId + "/price-adjustments")
                .then().statusCode(201).extract().path("id")).longValue();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> approveTask = () -> given()
                    .cookie("BUSCAVET_SESSION", tutorCookie)
                    .when().patch("/api/service-requests/" + reqId + "/price-adjustments/" + adjId + "/approve")
                    .statusCode();
            Callable<Integer> rejectTask = () -> given()
                    .cookie("BUSCAVET_SESSION", tutorCookie)
                    .when().patch("/api/service-requests/" + reqId + "/price-adjustments/" + adjId + "/reject")
                    .statusCode();

            Future<Integer> f1 = pool.submit(approveTask);
            Future<Integer> f2 = pool.submit(rejectTask);
            int s1 = f1.get();
            int s2 = f2.get();

            assertTrue((s1 == 200 && s2 == 409) || (s1 == 409 && s2 == 200),
                    "Expected one 200 and one 409 under concurrent decisions, got: " + s1 + " and " + s2);
            assertEquals(1, (s1 == 200 ? 1 : 0) + (s2 == 200 ? 1 : 0));
        } finally {
            pool.shutdownNow();
        }
    }
}
