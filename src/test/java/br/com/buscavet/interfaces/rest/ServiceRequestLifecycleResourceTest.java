package br.com.buscavet.interfaces.rest;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

@QuarkusTest
class ServiceRequestLifecycleResourceTest {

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

    private Long createVetProfile(String vetCookie, String name, String crmv, boolean homeService, List<String> specialties) {
        Number id = given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.ofEntries(
                        Map.entry("nome", name),
                        Map.entry("crmv", crmv),
                        Map.entry("email", uniqueEmail("vetprofile")),
                        Map.entry("telefone", "(11) 98888-1111"),
                        Map.entry("cidade", "São Paulo"),
                        Map.entry("especialidades", specialties),
                        Map.entry("acceptsInsurance", true),
                        Map.entry("insurances", List.of("Petlove Saúde")),
                        Map.entry("homeService", homeService),
                        Map.entry("clinicPrice", 100.00),
                        Map.entry("homeVisitPrice", homeService ? 200.00 : 100.00),
                        Map.entry("open24Hours", true),
                        Map.entry("weeklySchedule", List.of()),
                        Map.entry("latitude", -23.55052),
                        Map.entry("longitude", -46.63331)
                ))
                .when()
                .put("/api/vet-portal/me/profile")
                .then()
                .statusCode(200)
                .extract()
                .path("id");
        return id.longValue();
    }

    private Long createPet(String tutorCookie, String name) {
        Number id = given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "name", name,
                        "species", "DOG",
                        "breed", "Golden Retriever",
                        "size", "LARGE"
                ))
                .when()
                .post("/api/tutor/me/pets")
                .then()
                .statusCode(201)
                .extract()
                .path("id");
        return id.longValue();
    }

    @Test
    void fullHomeVisitLifecycleWithPrivacyTravelChatReviewsAndNotifications() {
        String vetCookie = registerAndGetCookie("Dra. Camila Vet", uniqueEmail("vet"), "VETERINARIAN");
        String tutorCookie = registerAndGetCookie("Lucas Tutor", uniqueEmail("tutor"), "TUTOR");
        String outsiderCookie = registerAndGetCookie("Intruso Externo", uniqueEmail("outsider"), "TUTOR");

        Long vetProfileId = createVetProfile(vetCookie, "Dra. Camila Vet", "CRMV-SP 90123", true, List.of("Clínica Geral", "Dermatologia"));
        Long petId = createPet(tutorCookie, "Thor");

        // 1. Tutor creates HOME_VISIT request with registered pet
        Number reqIdNum = given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.ofEntries(
                        Map.entry("vetProfileId", vetProfileId),
                        Map.entry("petId", petId),
                        Map.entry("specialty", "Dermatologia"),
                        Map.entry("modality", "HOME_VISIT"),
                        Map.entry("urgency", "IMMEDIATE"),
                        Map.entry("reason", "Coceira intensa na orelha"),
                        Map.entry("notes", "Thor é dócil, porte grande."),
                        Map.entry("serviceRegion", "Pinheiros, São Paulo"),
                        Map.entry("serviceAddress", "Rua dos Pinheiros, 900, Ap 42 - São Paulo"),
                        Map.entry("serviceLatitude", -23.5665),
                        Map.entry("serviceLongitude", -46.6915)
                ))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(201)
                .body("request.status", equalTo("PENDING"))
                .body("request.modality", equalTo("HOME_VISIT"))
                .body("request.petName", equalTo("Thor"))
                .body("request.addressRevealed", equalTo(true))
                .body("events.size()", equalTo(1))
                .extract()
                .path("request.id");
        long requestId = reqIdNum.longValue();

        // 2. Privacy check: before acceptance, Vet sees only region, NOT full address or exact coordinates
        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .when()
                .get("/api/service-requests/" + requestId)
                .then()
                .statusCode(200)
                .body("request.addressRevealed", equalTo(false))
                .body("request.serviceAddress", equalTo("Pinheiros, São Paulo"))
                .body("request.serviceLatitude", nullValue())
                .body("request.serviceLongitude", nullValue());

        // 3. Security checks while PENDING: outsider blocked (403), chat blocked (400), review blocked (400), invalid skip to complete blocked (409)
        given().cookie("BUSCAVET_SESSION", outsiderCookie)
                .when().get("/api/service-requests/" + requestId).then().statusCode(403);
        given().cookie("BUSCAVET_SESSION", tutorCookie)
                .when().get("/api/service-requests/" + requestId + "/messages").then().statusCode(400);
        given().cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("overallRating", 5))
                .when().post("/api/service-requests/" + requestId + "/reviews").then().statusCode(400);
        given().cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("note", "Tentando pular etapa"))
                .when().patch("/api/service-requests/" + requestId + "/complete").then().statusCode(409);

        // 4. Vet accepts request -> address revealed, travel estimate created, Tutor notified
        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("estimatedValue", 220.0, "note", "A caminho em breve"))
                .when()
                .patch("/api/service-requests/" + requestId + "/accept")
                .then()
                .statusCode(200)
                .body("request.status", equalTo("ACCEPTED"))
                .body("request.addressRevealed", equalTo(true))
                .body("request.serviceAddress", equalTo("Rua dos Pinheiros, 900, Ap 42 - São Paulo"))
                .body("travel.status", equalTo("NOT_STARTED"))
                .body("travel.approximate", equalTo(true))
                .body("travel.estimatedDistanceKm", greaterThan(0.0f));

        // 5. Travel tracking: start with sharing -> update GPS -> update ETA -> mark arrived (clears live coords!)
        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("currentLat", -23.555, "currentLng", -46.650, "shareLocation", true))
                .when()
                .post("/api/service-requests/" + requestId + "/travel/start")
                .then()
                .statusCode(200)
                .body("status", equalTo("EN_ROUTE"))
                .body("sharingActive", equalTo(true))
                .body("currentLat", equalTo(-23.555f));

        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("latitude", -23.561, "longitude", -46.675))
                .when()
                .patch("/api/service-requests/" + requestId + "/travel/location")
                .then()
                .statusCode(200)
                .body("currentLat", equalTo(-23.561f));

        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("etaMinutes", 12))
                .when()
                .patch("/api/service-requests/" + requestId + "/travel/eta")
                .then()
                .statusCode(200)
                .body("estimatedDurationMinutes", equalTo(12));

        // Tutor views travel live state; outsider blocked
        given().cookie("BUSCAVET_SESSION", tutorCookie)
                .when().get("/api/service-requests/" + requestId + "/travel")
                .then().statusCode(200).body("currentLat", equalTo(-23.561f));
        given().cookie("BUSCAVET_SESSION", outsiderCookie)
                .when().get("/api/service-requests/" + requestId + "/travel")
                .then().statusCode(403);

        // Arrived stops sharing and clears personal coordinates
        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .when()
                .patch("/api/service-requests/" + requestId + "/travel/arrived")
                .then()
                .statusCode(200)
                .body("status", equalTo("ARRIVED"))
                .body("sharingActive", equalTo(false))
                .body("currentLat", nullValue())
                .body("currentLng", nullValue());

        // 6. Chat per appointment: send, incremental afterId polling, markRead, outsider blocked
        Number firstMsgId = given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("content", "Olá doutora, já estamos na portaria!"))
                .when()
                .post("/api/service-requests/" + requestId + "/messages")
                .then()
                .statusCode(201)
                .body("mine", equalTo(true))
                .extract()
                .path("id");

        given().cookie("BUSCAVET_SESSION", outsiderCookie)
                .when().get("/api/service-requests/" + requestId + "/messages").then().statusCode(403);

        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .when()
                .get("/api/service-requests/" + requestId + "/messages")
                .then()
                .statusCode(200)
                .body("unreadCount", equalTo(1))
                .body("messages.size()", equalTo(1));

        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .when()
                .patch("/api/service-requests/" + requestId + "/messages/read")
                .then()
                .statusCode(200)
                .body("markedRead", equalTo(1));

        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("content", "Perfeito, subindo agora!"))
                .when()
                .post("/api/service-requests/" + requestId + "/messages")
                .then()
                .statusCode(201);

        // Incremental polling with afterId returns only the second message
        given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .queryParam("afterId", firstMsgId.longValue())
                .when()
                .get("/api/service-requests/" + requestId + "/messages")
                .then()
                .statusCode(200)
                .body("messages.size()", equalTo(1))
                .body("messages[0].content", equalTo("Perfeito, subindo agora!"));

        // 7. Start care -> Complete care -> Terminal state rejects further changes
        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("reason", "Exame otológico iniciado"))
                .when()
                .patch("/api/service-requests/" + requestId + "/start")
                .then()
                .statusCode(200)
                .body("request.status", equalTo("IN_PROGRESS"));

        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("estimatedValue", 240.0, "note", "Medicação aplicada e receita entregue"))
                .when()
                .patch("/api/service-requests/" + requestId + "/complete")
                .then()
                .statusCode(200)
                .body("request.status", equalTo("COMPLETED"))
                .body("request.canReview", equalTo(true));

        // Terminal transition rejected
        given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("reason", "Tarde demais"))
                .when()
                .patch("/api/service-requests/" + requestId + "/cancel")
                .then()
                .statusCode(409);

        // 8. Bilateral reviews + reputation update on public profile
        given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "overallRating", 5,
                        "criteriaRatings", Map.of("careQuality", 5, "punctuality", 5, "communication", 5, "professionalism", 5),
                        "comment", "Atendimento excelente e muito atenciosa com o Thor!"
                ))
                .when()
                .post("/api/service-requests/" + requestId + "/reviews")
                .then()
                .statusCode(201)
                .body("overallRating", equalTo(5))
                .body("moderationStatus", equalTo("PUBLISHED"));

        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "overallRating", 5,
                        "criteriaRatings", Map.of("communication", 5, "punctuality", 5, "organization", 5),
                        "comment", "Tutor muito organizado e atencioso."
                ))
                .when()
                .post("/api/service-requests/" + requestId + "/reviews")
                .then()
                .statusCode(201)
                .body("overallRating", equalTo(5));

        // Outsider cannot review
        given()
                .cookie("BUSCAVET_SESSION", outsiderCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("overallRating", 1))
                .when()
                .post("/api/service-requests/" + requestId + "/reviews")
                .then()
                .statusCode(403);

        // Request detail reflects bilateral ratings (vet + tutor)
        given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .when()
                .get("/api/service-requests/" + requestId)
                .then()
                .statusCode(200)
                .body("request.vetAverageRating", equalTo(5.0f))
                .body("request.vetReviewCount", equalTo(1))
                .body("request.tutorAverageRating", equalTo(5.0f))
                .body("request.tutorReviewCount", equalTo(1));

        // Public profile reflects updated averageRating and reviewCount
        given()
                .when()
                .get("/api/vet-portal/public/profiles/" + vetProfileId)
                .then()
                .statusCode(200)
                .body("averageRating", equalTo(5.0f))
                .body("reviewCount", equalTo(1));

        given()
                .when()
                .get("/api/vet-portal/public/profiles/" + vetProfileId + "/reviews")
                .then()
                .statusCode(200)
                .body("reviewCount", equalTo(1));

        given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .when()
                .get("/api/tutor/me/reviews")
                .then()
                .statusCode(200)
                .body("reviewCount", equalTo(1))
                .body("averageRating", equalTo(5.0f));

        // 9. Notifications received, paginated, and markable as read
        given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .when()
                .get("/api/notifications")
                .then()
                .statusCode(200)
                .body("unreadCount", greaterThanOrEqualTo(1))
                .body("items[0].id", notNullValue());

        given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .when()
                .patch("/api/notifications/read-all")
                .then()
                .statusCode(200)
                .body("markedRead", greaterThanOrEqualTo(1));

        // 10. Paginated listing & bucket counters
        given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .queryParam("bucket", "history")
                .queryParam("page", 0)
                .queryParam("size", 10)
                .when()
                .get("/api/tutor/me/requests")
                .then()
                .statusCode(200)
                .body("items.size()", equalTo(1))
                .body("counters.history", equalTo(1));
    }

    @Test
    void validatesSpecialtyModalityScheduleConflictsAndRejectionRules() {
        String vetCookie = registerAndGetCookie("Dr. Rafael Clínica", uniqueEmail("vetclinic"), "VETERINARIAN");
        String tutorCookie = registerAndGetCookie("Mariana Tutor", uniqueEmail("tutorclinic"), "TUTOR");

        // Clinic-only vet (homeService = false) with only "Cirurgia"
        Long vetProfileId = createVetProfile(vetCookie, "Dr. Rafael Clínica", "CRMV-SP 55110", false, List.of("Cirurgia"));

        // Incompatible specialty -> 400
        given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "vetProfileId", vetProfileId,
                        "petName", "Bolinha",
                        "petSpecies", "CAT",
                        "specialty", "Odontologia",
                        "modality", "CLINIC",
                        "urgency", "IMMEDIATE",
                        "reason", "Consulta dental"
                ))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(400);

        // HOME_VISIT on clinic-only vet -> 400
        given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "vetProfileId", vetProfileId,
                        "petName", "Bolinha",
                        "petSpecies", "CAT",
                        "specialty", "Cirurgia",
                        "modality", "HOME_VISIT",
                        "urgency", "IMMEDIATE",
                        "reason", "Avaliação pós-op",
                        "serviceAddress", "Rua A, 100"
                ))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(400);

        // Schedule availability endpoint works for tomorrow
        LocalDate tomorrow = LocalDate.now(ZoneId.of("America/Sao_Paulo")).plusDays(1);
        given()
                .queryParam("vetProfileId", vetProfileId)
                .queryParam("date", tomorrow.toString())
                .when()
                .get("/api/service-requests/availability")
                .then()
                .statusCode(200)
                .body("slots.size()", greaterThan(0));

        // Book a scheduled CLINIC appointment without registered pet (allowed!)
        Instant slot = ZonedDateTime.of(tomorrow, java.time.LocalTime.of(10, 0), ZoneId.of("America/Sao_Paulo"))
                .toInstant()
                .truncatedTo(ChronoUnit.SECONDS);

        Number firstReqId = given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "vetProfileId", vetProfileId,
                        "petName", "Bolinha",
                        "petSpecies", "CAT",
                        "specialty", "Cirurgia",
                        "modality", "CLINIC",
                        "urgency", "SCHEDULED",
                        "scheduledAt", slot.toString(),
                        "reason", "Avaliação pré-cirúrgica"
                ))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(201)
                .body("request.status", equalTo("PENDING"))
                .extract()
                .path("request.id");

        // Vet accepts scheduled appointment -> becomes SCHEDULED
        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("note", "Confirmado"))
                .when()
                .patch("/api/service-requests/" + firstReqId.longValue() + "/accept")
                .then()
                .statusCode(200)
                .body("request.status", equalTo("SCHEDULED"));

        // Travel tracking MUST be rejected for CLINIC modality (400)
        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("shareLocation", true))
                .when()
                .post("/api/service-requests/" + firstReqId.longValue() + "/travel/start")
                .then()
                .statusCode(400);

        // Second request at the exact same conflicting slot -> 409 Conflict!
        given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "vetProfileId", vetProfileId,
                        "petName", "Rex",
                        "petSpecies", "DOG",
                        "specialty", "Cirurgia",
                        "modality", "CLINIC",
                        "urgency", "SCHEDULED",
                        "scheduledAt", slot.toString(),
                        "reason", "Outro agendamento no mesmo horário"
                ))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(409);

        // Create another request and reject it -> cannot be accepted afterwards (409)
        Number rejectedId = given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "vetProfileId", vetProfileId,
                        "petName", "Rex",
                        "petSpecies", "DOG",
                        "specialty", "Cirurgia",
                        "modality", "CLINIC",
                        "urgency", "IMMEDIATE",
                        "reason", "Curativo"
                ))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(201)
                .extract()
                .path("request.id");

        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("reason", "Agenda lotada hoje"))
                .when()
                .patch("/api/service-requests/" + rejectedId.longValue() + "/reject")
                .then()
                .statusCode(200)
                .body("request.status", equalTo("REJECTED"))
                .body("request.rejectionReason", equalTo("Agenda lotada hoje"));

        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of())
                .when()
                .patch("/api/service-requests/" + rejectedId.longValue() + "/accept")
                .then()
                .statusCode(409);
    }

    @Test
    void enforcesSearchVsServiceLocationSeparationInvalidCoordsExpirationAndConcurrency() throws Exception {
        String vetCookie = registerAndGetCookie("Dra. Fernanda Domiciliar", uniqueEmail("vetexp"), "VETERINARIAN");
        String tutorCookie = registerAndGetCookie("Pedro Tutor", uniqueEmail("tutorexp"), "TUTOR");
        Long vetProfileId = createVetProfile(vetCookie, "Dra. Fernanda Domiciliar", "CRMV-SP 77321", true, List.of("Clínica Geral"));

        // 1. Invalid coordinates rejected (400)
        given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.ofEntries(
                        Map.entry("vetProfileId", vetProfileId),
                        Map.entry("petName", "Luna"),
                        Map.entry("petSpecies", "CAT"),
                        Map.entry("specialty", "Clínica Geral"),
                        Map.entry("modality", "HOME_VISIT"),
                        Map.entry("urgency", "IMMEDIATE"),
                        Map.entry("reason", "Febre"),
                        Map.entry("serviceAddress", "Rua Teste, 50"),
                        Map.entry("serviceLatitude", 999.0),
                        Map.entry("serviceLongitude", -46.6)
                ))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(400);

        // 2. Search location is stored separately from destination location, and access notes are hidden before acceptance
        Number expReqId = given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.ofEntries(
                        Map.entry("vetProfileId", vetProfileId),
                        Map.entry("petName", "Luna"),
                        Map.entry("petSpecies", "CAT"),
                        Map.entry("specialty", "Clínica Geral"),
                        Map.entry("modality", "HOME_VISIT"),
                        Map.entry("urgency", "IMMEDIATE"),
                        Map.entry("reason", "Avaliação rápida"),
                        Map.entry("serviceRegion", "Vila Mariana"),
                        Map.entry("serviceAddress", "Rua Domingos de Morais, 1200"),
                        Map.entry("serviceAccessNotes", "Portaria 2, interfone 404"),
                        Map.entry("serviceLatitude", -23.589),
                        Map.entry("serviceLongitude", -46.634),
                        Map.entry("searchLatitude", -23.550),
                        Map.entry("searchLongitude", -46.633),
                        Map.entry("expiresInSeconds", 1)
                ))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(201)
                .body("request.serviceAccessNotes", equalTo("Portaria 2, interfone 404"))
                .body("request.searchLatitude", equalTo(-23.550f))
                .body("request.serviceLatitude", equalTo(-23.589f))
                .extract()
                .path("request.id");

        // Wait >1s for expiration -> Vet attempting to accept expired request gets 409 Conflict, status becomes EXPIRED
        Thread.sleep(1300);
        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of())
                .when()
                .patch("/api/service-requests/" + expReqId.longValue() + "/accept")
                .then()
                .statusCode(409);

        given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .when()
                .get("/api/service-requests/" + expReqId.longValue())
                .then()
                .statusCode(200)
                .body("request.status", equalTo("EXPIRED"));

        // 3. Concurrent acceptance test: two threads try to accept the exact same PENDING request simultaneously
        Number raceReqId = given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.ofEntries(
                        Map.entry("vetProfileId", vetProfileId),
                        Map.entry("petName", "Max"),
                        Map.entry("petSpecies", "DOG"),
                        Map.entry("specialty", "Clínica Geral"),
                        Map.entry("modality", "CLINIC"),
                        Map.entry("urgency", "IMMEDIATE"),
                        Map.entry("reason", "Vacinação anual")
                ))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(201)
                .extract()
                .path("request.id");

        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var f1 = pool.submit(() -> given().cookie("BUSCAVET_SESSION", vetCookie).contentType(ContentType.JSON)
                    .body(Map.of()).when().patch("/api/service-requests/" + raceReqId.longValue() + "/accept").statusCode());
            var f2 = pool.submit(() -> given().cookie("BUSCAVET_SESSION", vetCookie).contentType(ContentType.JSON)
                    .body(Map.of()).when().patch("/api/service-requests/" + raceReqId.longValue() + "/accept").statusCode());
            int s1 = f1.get();
            int s2 = f2.get();
            org.junit.jupiter.api.Assertions.assertTrue(
                    (s1 == 200 && s2 == 409) || (s1 == 409 && s2 == 200),
                    "Expected exactly one 200 and one 409 on concurrent accept, got " + s1 + " and " + s2
            );
        } finally {
            pool.shutdownNow();
        }

        // 4. Period filter (today) on vet requests
        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .queryParam("bucket", "upcoming")
                .queryParam("period", "today")
                .when()
                .get("/api/vet-portal/me/requests")
                .then()
                .statusCode(200)
                .body("items.size()", greaterThanOrEqualTo(1));
    }

    @Test
    void enforcesFiveStarScaleDuplicatePreventionAndVetDashboardFilters() {
        String vetCookie = registerAndGetCookie("Dr. Rafael Escala", uniqueEmail("vet-scale"), "VETERINARIAN");
        String tutorCookie = registerAndGetCookie("Marina Escala", uniqueEmail("tutor-scale"), "TUTOR");
        Long vetProfileId = createVetProfile(vetCookie, "Dr. Rafael Escala", "CRMV-RJ 55441", true,
                List.of("Clínica Geral", "Ortopedia", "Dermatologia"));

        // Verify all 5 official rating scale labels & average/distribution updates across 5 completed requests
        int[] ratings = {1, 2, 3, 4, 5};
        String[] expectedLabels = {"Muito ruim", "Ruim", "Regular", "Bom", "Excelente"};
        long firstReqId = -1;

        for (int i = 0; i < ratings.length; i++) {
            Number reqIdNum = given()
                    .cookie("BUSCAVET_SESSION", tutorCookie)
                    .contentType(ContentType.JSON)
                    .body(Map.ofEntries(
                            Map.entry("vetProfileId", vetProfileId),
                            Map.entry("petName", "Pet" + (i + 1)),
                            Map.entry("petSpecies", "DOG"),
                            Map.entry("specialty", i == 0 ? "Ortopedia" : "Clínica Geral"),
                            Map.entry("modality", "CLINIC"),
                            Map.entry("urgency", "IMMEDIATE"),
                            Map.entry("reason", "Avaliação teste " + (i + 1))
                    ))
                    .when()
                    .post("/api/service-requests")
                    .then()
                    .statusCode(201)
                    .extract()
                    .path("request.id");
            long reqId = reqIdNum.longValue();
            if (i == 0) firstReqId = reqId;

            given().cookie("BUSCAVET_SESSION", vetCookie).contentType(ContentType.JSON)
                    .body(Map.of("estimatedValue", 100.0)).when().patch("/api/service-requests/" + reqId + "/accept").then().statusCode(200);
            if (i == 0) {
                given().cookie("BUSCAVET_SESSION", tutorCookie).contentType(ContentType.JSON)
                        .body(Map.of("content", "Mensagem de teste para preview")).when().post("/api/service-requests/" + reqId + "/messages").then().statusCode(201);
            }
            given().cookie("BUSCAVET_SESSION", vetCookie).contentType(ContentType.JSON)
                    .body(Map.of()).when().patch("/api/service-requests/" + reqId + "/start").then().statusCode(200);
            given().cookie("BUSCAVET_SESSION", vetCookie).contentType(ContentType.JSON)
                    .body(Map.of("estimatedValue", 100.0)).when().patch("/api/service-requests/" + reqId + "/complete").then().statusCode(200);

            // Tutor rates vet with ratings[i]
            given()
                    .cookie("BUSCAVET_SESSION", tutorCookie)
                    .contentType(ContentType.JSON)
                    .body(Map.of("overallRating", ratings[i], "comment", "Comentário nota " + ratings[i]))
                    .when()
                    .post("/api/service-requests/" + reqId + "/reviews")
                    .then()
                    .statusCode(201)
                    .body("overallRating", equalTo(ratings[i]))
                    .body("ratingLabel", equalTo(expectedLabels[i]))
                    .body("petName", equalTo("Pet" + (i + 1)));

            // Vet rates tutor with same scale
            given()
                    .cookie("BUSCAVET_SESSION", vetCookie)
                    .contentType(ContentType.JSON)
                    .body(Map.of("overallRating", ratings[i], "comment", "Avaliação do tutor " + ratings[i]))
                    .when()
                    .post("/api/service-requests/" + reqId + "/reviews")
                    .then()
                    .statusCode(201)
                    .body("ratingLabel", equalTo(expectedLabels[i]));
        }

        // Duplicate review strictly rejected with 409 Conflict (both sides)
        given().cookie("BUSCAVET_SESSION", tutorCookie).contentType(ContentType.JSON)
                .body(Map.of("overallRating", 5)).when().post("/api/service-requests/" + firstReqId + "/reviews").then().statusCode(409);
        given().cookie("BUSCAVET_SESSION", vetCookie).contentType(ContentType.JSON)
                .body(Map.of("overallRating", 4)).when().post("/api/service-requests/" + firstReqId + "/reviews").then().statusCode(409);

        // Out-of-bounds ratings rejected (0 and 6)
        given().cookie("BUSCAVET_SESSION", tutorCookie).contentType(ContentType.JSON)
                .body(Map.of("overallRating", 0)).when().post("/api/service-requests/" + firstReqId + "/reviews").then().statusCode(400);
        given().cookie("BUSCAVET_SESSION", tutorCookie).contentType(ContentType.JSON)
                .body(Map.of("overallRating", 6)).when().post("/api/service-requests/" + firstReqId + "/reviews").then().statusCode(400);

        // Average of 1+2+3+4+5 = 3.0, reviewCount = 5, distribution = 1 each
        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .when()
                .get("/api/vet-portal/me/reviews")
                .then()
                .statusCode(200)
                .body("averageRating", equalTo(3.0f))
                .body("reviewCount", equalTo(5))
                .body("distribution.'1'", equalTo(1))
                .body("distribution.'5'", equalTo(1))
                .body("reviews[0].petName", notNullValue());

        // Vet Dashboard filters (specialty, status, period=month) + estimatedEarnings + lastMessagePreview
        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .queryParam("bucket", "history")
                .queryParam("period", "month")
                .queryParam("specialty", "Ortopedia")
                .queryParam("status", "COMPLETED")
                .when()
                .get("/api/vet-portal/me/requests")
                .then()
                .statusCode(200)
                .body("items.size()", equalTo(1))
                .body("items[0].lastMessagePreview", equalTo("Mensagem de teste para preview"))
                .body("items[0].lastMessageAt", notNullValue())
                .body("counters.completed", equalTo(5))
                .body("estimatedEarnings", equalTo(500.0f));
    }
}
