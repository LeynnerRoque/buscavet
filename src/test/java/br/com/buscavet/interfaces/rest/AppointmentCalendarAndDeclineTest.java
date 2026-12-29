package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.service.ServiceRequestLifecycleService;
import br.com.buscavet.infrastructure.persistence.jpa.entities.EmailOutboxEntity;
import br.com.buscavet.infrastructure.persistence.jpa.repository.EmailOutboxRepository;
import br.com.buscavet.infrastructure.scheduler.ScheduleConfirmationJob;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@QuarkusTest
class AppointmentCalendarAndDeclineTest {

    private static final ZoneId BRAZIL_ZONE = ZoneId.of("America/Sao_Paulo");

    @Inject
    ServiceRequestLifecycleService lifecycleService;

    @Inject
    ScheduleConfirmationJob confirmationJob;

    @Inject
    EmailOutboxRepository emailOutboxRepository;

    @AfterEach
    void restoreClock() {
        lifecycleService.setClock(Clock.systemUTC());
    }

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

    private Long createVetProfileWithSchedule(String vetCookie, String name, String crmv, boolean homeService) {
        List<Map<String, Object>> weekly = List.of(
                Map.of("dayOfWeek", "MONDAY", "enabled", true, "startTime", "08:00", "endTime", "18:00"),
                Map.of("dayOfWeek", "TUESDAY", "enabled", true, "startTime", "08:00", "endTime", "18:00"),
                Map.of("dayOfWeek", "WEDNESDAY", "enabled", true, "startTime", "08:00", "endTime", "18:00"),
                Map.of("dayOfWeek", "THURSDAY", "enabled", true, "startTime", "08:00", "endTime", "18:00"),
                Map.of("dayOfWeek", "FRIDAY", "enabled", true, "startTime", "08:00", "endTime", "18:00"),
                Map.of("dayOfWeek", "SATURDAY", "enabled", true, "startTime", "08:00", "endTime", "18:00"),
                Map.of("dayOfWeek", "SUNDAY", "enabled", true, "startTime", "08:00", "endTime", "18:00")
        );
        Number id = given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.ofEntries(
                        Map.entry("nome", name),
                        Map.entry("crmv", crmv),
                        Map.entry("email", uniqueEmail("vetcal")),
                        Map.entry("telefone", "(11) 98888-2222"),
                        Map.entry("cidade", "São Paulo"),
                        Map.entry("especialidades", List.of("Clínica Geral", "Dermatologia")),
                        Map.entry("acceptsInsurance", false),
                        Map.entry("insurances", List.of()),
                        Map.entry("homeService", homeService),
                        Map.entry("clinicPrice", 150.00),
                        Map.entry("homeVisitPrice", homeService ? 220.00 : 150.00),
                        Map.entry("open24Hours", false),
                        Map.entry("weeklySchedule", weekly),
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
                        "breed", "SRD",
                        "size", "MEDIUM"
                ))
                .when()
                .post("/api/tutor/me/pets")
                .then()
                .statusCode(201)
                .extract()
                .path("id");
        return id.longValue();
    }

    private Map<String, Object> scheduledPayload(Long vetProfileId, Long petId, String modality, Instant scheduledAt) {
        if ("HOME_VISIT".equals(modality)) {
            return Map.ofEntries(
                    Map.entry("vetProfileId", vetProfileId),
                    Map.entry("petId", petId),
                    Map.entry("specialty", "Clínica Geral"),
                    Map.entry("modality", "HOME_VISIT"),
                    Map.entry("urgency", "SCHEDULED"),
                    Map.entry("scheduledAt", scheduledAt.toString()),
                    Map.entry("durationMinutes", 45),
                    Map.entry("reason", "Consulta domiciliar agendada"),
                    Map.entry("serviceRegion", "Pinheiros, São Paulo"),
                    Map.entry("serviceAddress", "Rua Teodoro Sampaio, 1200 - São Paulo"),
                    Map.entry("serviceLatitude", -23.562),
                    Map.entry("serviceLongitude", -46.685)
            );
        }
        return Map.ofEntries(
                Map.entry("vetProfileId", vetProfileId),
                Map.entry("petId", petId),
                Map.entry("specialty", "Clínica Geral"),
                Map.entry("modality", "CLINIC"),
                Map.entry("urgency", "SCHEDULED"),
                Map.entry("scheduledAt", scheduledAt.toString()),
                Map.entry("durationMinutes", 45),
                Map.entry("reason", "Consulta clínica agendada")
        );
    }

    @Test
    void calendarAvailabilityManualBlocksAndHomeVisitTravelBuffer() {
        String vetCookie = registerAndGetCookie("Dra. Helena Agenda", uniqueEmail("vet-agenda"), "VETERINARIAN");
        String tutorCookie = registerAndGetCookie("Bruno Tutor", uniqueEmail("tutor-agenda"), "TUTOR");
        Long vetProfileId = createVetProfileWithSchedule(vetCookie, "Dra. Helena Agenda", "CRMV-SP 71001", true);
        Long petId = createPet(tutorCookie, "Bidu");

        LocalDate targetDate = LocalDate.now(BRAZIL_ZONE).plusDays(3);
        LocalDate endDate = targetDate.plusDays(6);

        // 1. Period availability returns days + nextAvailable slot (0m buffer for CLINIC, 30m for HOME_VISIT)
        given()
                .queryParam("vetProfileId", vetProfileId)
                .queryParam("from", targetDate.toString())
                .queryParam("to", endDate.toString())
                .queryParam("modality", "CLINIC")
                .when()
                .get("/api/service-requests/calendar/availability")
                .then()
                .statusCode(200)
                .body("slotDurationMinutes", equalTo(45))
                .body("travelBufferMinutes", equalTo(0))
                .body("nextAvailable.startIso", notNullValue())
                .body("nextAvailable.label", notNullValue())
                .body("days.size()", equalTo(7));

        given()
                .queryParam("vetProfileId", vetProfileId)
                .queryParam("from", targetDate.toString())
                .queryParam("to", endDate.toString())
                .queryParam("modality", "HOME_VISIT")
                .when()
                .get("/api/service-requests/calendar/availability")
                .then()
                .statusCode(200)
                .body("travelBufferMinutes", equalTo(30));

        // 2. Vet blocks 09:30 - 11:00 on targetDate
        Instant blockStart = ZonedDateTime.of(targetDate, LocalTime.of(9, 30), BRAZIL_ZONE).toInstant();
        Instant blockEnd = ZonedDateTime.of(targetDate, LocalTime.of(11, 0), BRAZIL_ZONE).toInstant();

        Number blockIdNum = given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "startAt", blockStart.toString(),
                        "endAt", blockEnd.toString(),
                        "reason", "Cirurgia externa"
                ))
                .when()
                .post("/api/vet-portal/me/schedule-blocks")
                .then()
                .statusCode(201)
                .body("reason", equalTo("Cirurgia externa"))
                .extract()
                .path("id");
        long blockId = blockIdNum.longValue();

        // 3. Slot inside block is marked BLOCKED and booking returns 409 Conflict
        List<Map<String, Object>> slotsWithBlock = given()
                .queryParam("vetProfileId", vetProfileId)
                .queryParam("date", targetDate.toString())
                .queryParam("modality", "CLINIC")
                .when()
                .get("/api/service-requests/availability")
                .then()
                .statusCode(200)
                .extract()
                .path("slots");

        Map<String, Object> slot0930 = slotsWithBlock.stream()
                .filter(s -> "09:30".equals(s.get("label")))
                .findFirst()
                .orElseThrow();
        assertEquals(Boolean.FALSE, slot0930.get("available"));
        assertEquals("BLOCKED", slot0930.get("status"));

        given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(scheduledPayload(vetProfileId, petId, "CLINIC", blockStart))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(409);

        // 4. Vet calendar shows manual block; removing block releases the slot
        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .queryParam("from", targetDate.toString())
                .queryParam("to", targetDate.toString())
                .when()
                .get("/api/vet-portal/me/calendar")
                .then()
                .statusCode(200)
                .body("blocks.size()", equalTo(1));

        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .when()
                .delete("/api/vet-portal/me/schedule-blocks/" + blockId)
                .then()
                .statusCode(204);

        // 5. Home visit booking at 10:15 blocks 10:15 (45m) + 30m travel buffer -> 11:00 is unavailable for HOME_VISIT
        Instant slot1015 = ZonedDateTime.of(targetDate, LocalTime.of(10, 15), BRAZIL_ZONE).toInstant();
        given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(scheduledPayload(vetProfileId, petId, "HOME_VISIT", slot1015))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(201);

        List<Map<String, Object>> homeSlots = given()
                .queryParam("vetProfileId", vetProfileId)
                .queryParam("date", targetDate.toString())
                .queryParam("modality", "HOME_VISIT")
                .when()
                .get("/api/service-requests/availability")
                .then()
                .statusCode(200)
                .extract()
                .path("slots");

        Map<String, Object> slot1100 = homeSlots.stream()
                .filter(s -> "11:00".equals(s.get("label")))
                .findFirst()
                .orElseThrow();
        Map<String, Object> slot1145 = homeSlots.stream()
                .filter(s -> "11:45".equals(s.get("label")))
                .findFirst()
                .orElseThrow();

        assertEquals(Boolean.FALSE, slot1100.get("available"), "11:00 must respect 30-min home-visit travel buffer after 10:15+45m");
        assertEquals(Boolean.TRUE, slot1145.get("available"), "11:45 should be available after buffer clears at 11:30");
    }

    @Test
    void declineWindow4h8h12hAutomaticConfirmationIdempotencyAndLateDeclineBlock() {
        String vetCookie = registerAndGetCookie("Dr. Rafael Prazos", uniqueEmail("vet-prazos"), "VETERINARIAN");
        String tutorCookie = registerAndGetCookie("Carla Tutor", uniqueEmail("tutor-prazos"), "TUTOR");
        Long vetProfileId = createVetProfileWithSchedule(vetCookie, "Dr. Rafael Prazos", "CRMV-SP 72002", true);
        Long petId = createPet(tutorCookie, "Mel");

        // Fix deterministic base time: tomorrow 09:00 Brazil time
        LocalDate baseDate = LocalDate.now(BRAZIL_ZONE).plusDays(2);
        Instant t0 = ZonedDateTime.of(baseDate, LocalTime.of(9, 0), BRAZIL_ZONE).toInstant();
        lifecycleService.setClock(Clock.fixed(t0, BRAZIL_ZONE));

        // Case A: <= 24h lead (18 hours ahead -> tomorrow 03:00? Use 18h ahead within working hours: baseDate 17:00 = 8h ahead!)
        Instant slot8hAhead = ZonedDateTime.of(baseDate, LocalTime.of(17, 0), BRAZIL_ZONE).toInstant();
        Number req4hNum = given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(scheduledPayload(vetProfileId, petId, "CLINIC", slot8hAhead))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(201)
                .extract()
                .path("request.id");
        long req4h = req4hNum.longValue();

        String deadline4hStr = given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of())
                .when()
                .patch("/api/service-requests/" + req4h + "/accept")
                .then()
                .statusCode(200)
                .body("request.status", equalTo("SCHEDULED"))
                .body("request.canDecline", equalTo(true))
                .extract()
                .path("request.declineDeadline");
        assertEquals(t0.plus(Duration.ofHours(4)), Instant.parse(deadline4hStr), "<=24h lead must grant 4h decline window");

        // Case B: 24h - 72h lead (48 hours ahead -> +2 days 09:00) -> 8h decline window
        Instant slot48hAhead = ZonedDateTime.of(baseDate.plusDays(2), LocalTime.of(9, 0), BRAZIL_ZONE).toInstant();
        Number req8hNum = given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(scheduledPayload(vetProfileId, petId, "CLINIC", slot48hAhead))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(201)
                .extract()
                .path("request.id");
        long req8h = req8hNum.longValue();

        String deadline8hStr = given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of())
                .when()
                .patch("/api/service-requests/" + req8h + "/accept")
                .then()
                .statusCode(200)
                .extract()
                .path("request.declineDeadline");
        assertEquals(t0.plus(Duration.ofHours(8)), Instant.parse(deadline8hStr), "24h-72h lead must grant 8h decline window");

        // Case C: > 72h lead (5 days ahead -> +5 days 10:15) -> 12h decline window
        Instant slot5dAhead = ZonedDateTime.of(baseDate.plusDays(5), LocalTime.of(10, 15), BRAZIL_ZONE).toInstant();
        Number req12hNum = given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(scheduledPayload(vetProfileId, petId, "CLINIC", slot5dAhead))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(201)
                .extract()
                .path("request.id");
        long req12h = req12hNum.longValue();

        String deadline12hStr = given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of())
                .when()
                .patch("/api/service-requests/" + req12h + "/accept")
                .then()
                .statusCode(200)
                .extract()
                .path("request.declineDeadline");
        assertEquals(t0.plus(Duration.ofHours(12)), Instant.parse(deadline12hStr), ">72h lead must grant 12h decline window");

        // Decline WITHIN window on req12h: blank reason -> 400; valid reason -> 200 DECLINED + slot freed + occurrence + email
        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("reason", ""))
                .when()
                .patch("/api/service-requests/" + req12h + "/decline")
                .then()
                .statusCode(400);

        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("reason", "Emergência cirúrgica imprevista na clínica"))
                .when()
                .patch("/api/service-requests/" + req12h + "/decline")
                .then()
                .statusCode(200)
                .body("request.status", equalTo("DECLINED"))
                .body("request.canDecline", equalTo(false))
                .body("request.declineReason", equalTo("Emergência cirúrgica imprevista na clínica"));

        // Occurrence recorded for decline
        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .when()
                .get("/api/service-requests/" + req12h + "/occurrences")
                .then()
                .statusCode(200)
                .body("size()", equalTo(1))
                .body("[0].occurrenceType", equalTo("VET_DECLINED_AFTER_ACCEPT"));

        // Slot 5 days ahead 10:15 is immediately AVAILABLE again
        List<Map<String, Object>> freedSlots = given()
                .queryParam("vetProfileId", vetProfileId)
                .queryParam("date", baseDate.plusDays(5).toString())
                .queryParam("modality", "CLINIC")
                .when()
                .get("/api/service-requests/availability")
                .then()
                .statusCode(200)
                .extract()
                .path("slots");
        Map<String, Object> freed1015 = freedSlots.stream()
                .filter(s -> "10:15".equals(s.get("label")))
                .findFirst()
                .orElseThrow();
        assertEquals(Boolean.TRUE, freed1015.get("available"), "Declined slot must be released immediately");

        // Advance clock to t0 + 4h + 1s (past req4h deadline, still before req8h deadline)
        lifecycleService.setClock(Clock.fixed(t0.plus(Duration.ofHours(4)).plusSeconds(1), BRAZIL_ZONE));

        // Run persistent scheduler job (simulating execution / restart recovery)
        confirmationJob.processDueSchedules();

        // req4h is now CONFIRMED, while req8h is still SCHEDULED
        given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .when()
                .get("/api/service-requests/" + req4h)
                .then()
                .statusCode(200)
                .body("request.status", equalTo("CONFIRMED"))
                .body("request.confirmedAt", notNullValue())
                .body("request.canDecline", equalTo(false));

        // Idempotency check: second execution of confirmDueScheduledAppointments promotes 0 records
        assertEquals(0, lifecycleService.confirmDueScheduledAppointments());

        // Email outbox received SCHEDULE_CONFIRMED & SCHEDULE_DECLINED_BY_VET emails
        List<EmailOutboxEntity> outboxItems = emailOutboxRepository.listAll();
        assertTrue(outboxItems.stream()
                .anyMatch(e -> e.subject != null && e.subject.toLowerCase().contains("confirmado")),
                "Outbox must enqueue SCHEDULE_CONFIRMED email");
        assertTrue(outboxItems.stream()
                .anyMatch(e -> e.subject != null && e.subject.toLowerCase().contains("desist")),
                "Outbox must enqueue SCHEDULE_DECLINED_BY_VET email");

        // Delayed job protection: advance clock past req8h deadline (t0 + 8h + 5s) WITHOUT running job!
        lifecycleService.setClock(Clock.fixed(t0.plus(Duration.ofHours(8)).plusSeconds(5), BRAZIL_ZONE));

        // Vet tries to decline late -> MUST be blocked with 409 Conflict, and req8h lazily confirmed!
        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("reason", "Tentativa fora do prazo"))
                .when()
                .patch("/api/service-requests/" + req8h + "/decline")
                .then()
                .statusCode(409);

        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .when()
                .get("/api/service-requests/" + req8h)
                .then()
                .statusCode(200)
                .body("request.status", equalTo("CONFIRMED"))
                .body("request.canDecline", equalTo(false));
    }

    @Test
    void concurrentBookingRaceAllowsOnlyOneAndReturns409ForSecond() throws Exception {
        String vetCookie = registerAndGetCookie("Dra. Lucia Race", uniqueEmail("vet-race"), "VETERINARIAN");
        String tutorACookie = registerAndGetCookie("Tutor A", uniqueEmail("tutor-race-a"), "TUTOR");
        String tutorBCookie = registerAndGetCookie("Tutor B", uniqueEmail("tutor-race-b"), "TUTOR");

        Long vetProfileId = createVetProfileWithSchedule(vetCookie, "Dra. Lucia Race", "CRMV-SP 73003", false);
        Long petA = createPet(tutorACookie, "Rex");
        Long petB = createPet(tutorBCookie, "Lola");

        LocalDate raceDate = LocalDate.now(BRAZIL_ZONE).plusDays(4);
        Instant contestedSlot = ZonedDateTime.of(raceDate, LocalTime.of(14, 0), BRAZIL_ZONE).toInstant();

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);

        try {
            Callable<Integer> callA = () -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return given()
                        .cookie("BUSCAVET_SESSION", tutorACookie)
                        .contentType(ContentType.JSON)
                        .body(scheduledPayload(vetProfileId, petA, "CLINIC", contestedSlot))
                        .when()
                        .post("/api/service-requests")
                        .getStatusCode();
            };
            Callable<Integer> callB = () -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return given()
                        .cookie("BUSCAVET_SESSION", tutorBCookie)
                        .contentType(ContentType.JSON)
                        .body(scheduledPayload(vetProfileId, petB, "CLINIC", contestedSlot))
                        .when()
                        .post("/api/service-requests")
                        .getStatusCode();
            };

            Future<Integer> fA = pool.submit(callA);
            Future<Integer> fB = pool.submit(callB);
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            List<Integer> codes = new ArrayList<>();
            codes.add(fA.get(15, TimeUnit.SECONDS));
            codes.add(fB.get(15, TimeUnit.SECONDS));
            codes.sort(Integer::compareTo);

            assertEquals(List.of(201, 409), codes, "Exactly one booking must succeed (201) and the other must get 409 Conflict");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void rejectCancelAndExpirationReleaseSlotsAndRecordOccurrences() {
        String vetCookie = registerAndGetCookie("Dr. Fabio Release", uniqueEmail("vet-rel"), "VETERINARIAN");
        String tutorCookie = registerAndGetCookie("Marina Tutor", uniqueEmail("tutor-rel"), "TUTOR");
        Long vetProfileId = createVetProfileWithSchedule(vetCookie, "Dr. Fabio Release", "CRMV-SP 74004", false);
        Long petId = createPet(tutorCookie, "Pipoca");

        LocalDate targetDate = LocalDate.now(BRAZIL_ZONE).plusDays(5);
        Instant slot0800 = ZonedDateTime.of(targetDate, LocalTime.of(8, 0), BRAZIL_ZONE).toInstant();

        // 1. Scheduled reject requires mandatory reason and releases slot
        Number req1Num = given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(scheduledPayload(vetProfileId, petId, "CLINIC", slot0800))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(201)
                .extract()
                .path("request.id");
        long req1 = req1Num.longValue();

        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("reason", ""))
                .when()
                .patch("/api/service-requests/" + req1 + "/reject")
                .then()
                .statusCode(400);

        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("reason", "Indisponível para este procedimento na data"))
                .when()
                .patch("/api/service-requests/" + req1 + "/reject")
                .then()
                .statusCode(200)
                .body("request.status", equalTo("REJECTED"));

        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .when()
                .get("/api/service-requests/" + req1 + "/occurrences")
                .then()
                .statusCode(200)
                .body("[0].occurrenceType", equalTo("VET_INITIAL_REJECT"));

        // 2. Re-booking the SAME 08:00 slot succeeds because rejection released it; then expires
        Number req2Num = given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.ofEntries(
                        Map.entry("vetProfileId", vetProfileId),
                        Map.entry("petId", petId),
                        Map.entry("specialty", "Clínica Geral"),
                        Map.entry("modality", "CLINIC"),
                        Map.entry("urgency", "SCHEDULED"),
                        Map.entry("scheduledAt", slot0800.toString()),
                        Map.entry("durationMinutes", 45),
                        Map.entry("expiresInSeconds", 2),
                        Map.entry("reason", "Teste de expiração")
                ))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(201)
                .extract()
                .path("request.id");
        long req2 = req2Num.longValue();

        lifecycleService.setClock(Clock.fixed(Instant.now().plusSeconds(10), BRAZIL_ZONE));
        assertTrue(lifecycleService.expireOverduePendingRequests() >= 1);

        given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .when()
                .get("/api/service-requests/" + req2)
                .then()
                .statusCode(200)
                .body("request.status", equalTo("EXPIRED"));

        // 3. Tutor cancels an accepted scheduled appointment -> slot released & occurrence recorded
        lifecycleService.setClock(Clock.systemUTC());
        Number req3Num = given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(scheduledPayload(vetProfileId, petId, "CLINIC", slot0800))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(201)
                .extract()
                .path("request.id");
        long req3 = req3Num.longValue();

        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of())
                .when()
                .patch("/api/service-requests/" + req3 + "/accept")
                .then()
                .statusCode(200);

        given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("reason", "Imprevisto pessoal"))
                .when()
                .patch("/api/service-requests/" + req3 + "/cancel")
                .then()
                .statusCode(200)
                .body("request.status", equalTo("CANCELLED"));

        given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .when()
                .get("/api/service-requests/" + req3 + "/occurrences")
                .then()
                .statusCode(200)
                .body("occurrenceType", hasItem("TUTOR_CANCELLED_IN_WINDOW"));
    }

    @Test
    void securityIdorIsolationAndLegacyConfirmBypassBlocked() {
        String vetACookie = registerAndGetCookie("Dra. Vet A", uniqueEmail("vet-sec-a"), "VETERINARIAN");
        String vetBCookie = registerAndGetCookie("Dr. Vet B", uniqueEmail("vet-sec-b"), "VETERINARIAN");
        String tutorACookie = registerAndGetCookie("Tutor Sec A", uniqueEmail("tutor-sec-a"), "TUTOR");
        String tutorBCookie = registerAndGetCookie("Tutor Sec B", uniqueEmail("tutor-sec-b"), "TUTOR");

        Long vetAId = createVetProfileWithSchedule(vetACookie, "Dra. Vet A", "CRMV-SP 75005", false);
        createVetProfileWithSchedule(vetBCookie, "Dr. Vet B", "CRMV-SP 75006", false);
        Long petA = createPet(tutorACookie, "Toby");

        // Unauthenticated calendar/blocks endpoints rejected with 401
        given().when().get("/api/vet-portal/me/calendar").then().statusCode(401);
        given().when().get("/api/tutor/me/calendar").then().statusCode(401);
        given().when().get("/api/vet-portal/me/schedule-blocks").then().statusCode(401);

        LocalDate targetDate = LocalDate.now(BRAZIL_ZONE).plusDays(6);
        Instant slot = ZonedDateTime.of(targetDate, LocalTime.of(15, 30), BRAZIL_ZONE).toInstant();

        // Vet A creates a schedule block; Vet B cannot delete Vet A's block
        Number blkIdNum = given()
                .cookie("BUSCAVET_SESSION", vetACookie)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "startAt", ZonedDateTime.of(targetDate, LocalTime.of(13, 0), BRAZIL_ZONE).toInstant().toString(),
                        "endAt", ZonedDateTime.of(targetDate, LocalTime.of(14, 0), BRAZIL_ZONE).toInstant().toString(),
                        "reason", "Almoço"
                ))
                .when()
                .post("/api/vet-portal/me/schedule-blocks")
                .then()
                .statusCode(201)
                .extract()
                .path("id");
        long blkId = blkIdNum.longValue();

        given()
                .cookie("BUSCAVET_SESSION", vetBCookie)
                .when()
                .delete("/api/vet-portal/me/schedule-blocks/" + blkId)
                .then()
                .statusCode(404);

        // Tutor A schedules with Vet A; Vet A accepts
        Number reqIdNum = given()
                .cookie("BUSCAVET_SESSION", tutorACookie)
                .contentType(ContentType.JSON)
                .body(scheduledPayload(vetAId, petA, "CLINIC", slot))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(201)
                .extract()
                .path("request.id");
        long reqId = reqIdNum.longValue();

        given()
                .cookie("BUSCAVET_SESSION", vetACookie)
                .contentType(ContentType.JSON)
                .body(Map.of())
                .when()
                .patch("/api/service-requests/" + reqId + "/accept")
                .then()
                .statusCode(200);

        // Tutor A cannot decline on behalf of vet (403); Vet B cannot decline Vet A's appointment (403)
        given()
                .cookie("BUSCAVET_SESSION", tutorACookie)
                .contentType(ContentType.JSON)
                .body(Map.of("reason", "Tentativa indevida"))
                .when()
                .patch("/api/service-requests/" + reqId + "/decline")
                .then()
                .statusCode(403);

        given()
                .cookie("BUSCAVET_SESSION", vetBCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("reason", "Tentativa indevida"))
                .when()
                .patch("/api/service-requests/" + reqId + "/decline")
                .then()
                .statusCode(403);

        // Tutor B cannot read Tutor A's occurrences (403) and does NOT see Tutor A's appointment on Tutor B's calendar
        given()
                .cookie("BUSCAVET_SESSION", tutorBCookie)
                .when()
                .get("/api/service-requests/" + reqId + "/occurrences")
                .then()
                .statusCode(403);

        given()
                .cookie("BUSCAVET_SESSION", tutorBCookie)
                .queryParam("from", targetDate.toString())
                .queryParam("to", targetDate.toString())
                .when()
                .get("/api/tutor/me/calendar")
                .then()
                .statusCode(200)
                .body("appointments.size()", equalTo(0));

        given()
                .cookie("BUSCAVET_SESSION", tutorACookie)
                .queryParam("from", targetDate.toString())
                .queryParam("to", targetDate.toString())
                .when()
                .get("/api/tutor/me/calendar")
                .then()
                .statusCode(200)
                .body("appointments.size()", greaterThan(0));

        // Legacy status endpoint MUST NOT allow manual CONFIRMED bypass (409)
        given()
                .cookie("BUSCAVET_SESSION", vetACookie)
                .contentType(ContentType.JSON)
                .body(Map.of("status", "CONFIRMED"))
                .when()
                .patch("/api/vet-portal/me/service-requests/" + reqId + "/status")
                .then()
                .statusCode(409);

        assertNotNull(vetAId);
        assertFalse(vetACookie.isBlank());
    }
}
