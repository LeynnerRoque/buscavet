package br.com.buscavet.interfaces.rest;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;

@QuarkusTest
class ChatPrivacyAndNotificationsTest {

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

    private Long createVetProfile(String vetCookie, String name, String crmv) {
        Number id = given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.ofEntries(
                        Map.entry("nome", name),
                        Map.entry("crmv", crmv),
                        Map.entry("email", uniqueEmail("vetprofile")),
                        Map.entry("telefone", "(11) 98888-2222"),
                        Map.entry("cidade", "São Paulo"),
                        Map.entry("especialidades", List.of("Clínica Geral")),
                        Map.entry("acceptsInsurance", false),
                        Map.entry("insurances", List.of()),
                        Map.entry("homeService", true),
                        Map.entry("clinicPrice", 150.00),
                        Map.entry("homeVisitPrice", 200.00),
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

    private Long createAcceptedRequest(String tutorCookie, String vetCookie, Long vetProfileId, String petName) {
        Number idNum = given()
                .cookie("BUSCAVET_SESSION", tutorCookie)
                .contentType(ContentType.JSON)
                .body(Map.ofEntries(
                        Map.entry("vetProfileId", vetProfileId),
                        Map.entry("petName", petName),
                        Map.entry("petSpecies", "DOG"),
                        Map.entry("specialty", "Clínica Geral"),
                        Map.entry("modality", "CLINIC"),
                        Map.entry("urgency", "IMMEDIATE"),
                        Map.entry("reason", "Consulta de rotina para " + petName)
                ))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(201)
                .extract()
                .path("request.id");
        long reqId = idNum.longValue();

        given()
                .cookie("BUSCAVET_SESSION", vetCookie)
                .contentType(ContentType.JSON)
                .body(Map.of("note", "Aceito"))
                .when()
                .patch("/api/service-requests/" + reqId + "/accept")
                .then()
                .statusCode(200)
                .body("request.status", equalTo("ACCEPTED"));

        return reqId;
    }

    @Test
    void enforcesStrictParticipantIsolationAndAppointmentScopingAndPrivateNotifications() {
        String tutorACookie = registerAndGetCookie("Tutor Alpha", uniqueEmail("tutorA"), "TUTOR");
        String tutorBCookie = registerAndGetCookie("Tutor Beta", uniqueEmail("tutorB"), "TUTOR");
        String vetACookie = registerAndGetCookie("Dra. Vet Alpha", uniqueEmail("vetA"), "VETERINARIAN");
        String vetBCookie = registerAndGetCookie("Dr. Vet Beta", uniqueEmail("vetB"), "VETERINARIAN");

        Long vetAProfileId = createVetProfile(vetACookie, "Dra. Vet Alpha", "CRMV-SP 55101");
        createVetProfile(vetBCookie, "Dr. Vet Beta", "CRMV-SP 55102");

        // Two distinct appointments between the SAME Tutor A and Vet A
        long req1 = createAcceptedRequest(tutorACookie, vetACookie, vetAProfileId, "Rex");
        long req2 = createAcceptedRequest(tutorACookie, vetACookie, vetAProfileId, "Luna");

        String sensitiveText1 = "Sintoma privado do Rex: medicação XYZ-991";
        String sensitiveText2 = "Detalhes privados da Luna: alergia ABC-772";

        // 1. Tutor A sends messages in req1 and req2
        given()
                .cookie("BUSCAVET_SESSION", tutorACookie)
                .contentType(ContentType.JSON)
                .body(Map.of("content", sensitiveText1))
                .when()
                .post("/api/service-requests/" + req1 + "/messages")
                .then()
                .statusCode(201);

        given()
                .cookie("BUSCAVET_SESSION", tutorACookie)
                .contentType(ContentType.JSON)
                .body(Map.of("content", sensitiveText2))
                .when()
                .post("/api/service-requests/" + req2 + "/messages")
                .then()
                .statusCode(201);

        // 2. Unauthenticated callers are rejected with 401 on all chat operations
        given().when().get("/api/service-requests/" + req1 + "/messages").then().statusCode(401);
        given().contentType(ContentType.JSON).body(Map.of("content", "anon"))
                .when().post("/api/service-requests/" + req1 + "/messages").then().statusCode(401);
        given().when().patch("/api/service-requests/" + req1 + "/messages/read").then().statusCode(401);

        // 3. IDOR protection: Tutor B and Vet B cannot read, send, or mark read on req1
        for (String outsiderCookie : List.of(tutorBCookie, vetBCookie)) {
            given().cookie("BUSCAVET_SESSION", outsiderCookie)
                    .when().get("/api/service-requests/" + req1 + "/messages").then().statusCode(403);
            given().cookie("BUSCAVET_SESSION", outsiderCookie)
                    .contentType(ContentType.JSON).body(Map.of("content", "intrusão"))
                    .when().post("/api/service-requests/" + req1 + "/messages").then().statusCode(403);
            given().cookie("BUSCAVET_SESSION", outsiderCookie)
                    .when().patch("/api/service-requests/" + req1 + "/messages/read").then().statusCode(403);
        }

        // 4. Isolation per appointment: req1 history does NOT leak req2 messages and vice-versa
        given().cookie("BUSCAVET_SESSION", vetACookie)
                .when().get("/api/service-requests/" + req1 + "/messages")
                .then()
                .statusCode(200)
                .body("messages.size()", equalTo(1))
                .body("messages[0].content", equalTo(sensitiveText1))
                .body("unreadCount", equalTo(1));

        given().cookie("BUSCAVET_SESSION", vetACookie)
                .when().get("/api/service-requests/" + req2 + "/messages")
                .then()
                .statusCode(200)
                .body("messages.size()", equalTo(1))
                .body("messages[0].content", equalTo(sensitiveText2))
                .body("unreadCount", equalTo(1));

        // 5. Privacy/LGPD in notifications: Vet A receives CHAT_MESSAGE notifications identifying
        //    the appointment without exposing raw message body content
        given().cookie("BUSCAVET_SESSION", vetACookie)
                .when().get("/api/notifications")
                .then()
                .statusCode(200)
                .body("items.find { it.type == 'CHAT_MESSAGE' && it.referenceRequestId == " + req1 + " }.message",
                        not(containsString("XYZ-991")))
                .body("items.find { it.type == 'CHAT_MESSAGE' && it.referenceRequestId == " + req1 + " }.message",
                        containsString("#" + req1))
                .body("items.find { it.type == 'CHAT_MESSAGE' && it.referenceRequestId == " + req2 + " }.message",
                        not(containsString("ABC-772")));

        // 6. Marking req1 as read updates ONLY req1 messages & req1 notification — req2 stays unread!
        given().cookie("BUSCAVET_SESSION", vetACookie)
                .when().patch("/api/service-requests/" + req1 + "/messages/read")
                .then()
                .statusCode(200)
                .body("markedRead", equalTo(1));

        given().cookie("BUSCAVET_SESSION", vetACookie)
                .when().get("/api/service-requests/" + req1 + "/messages")
                .then()
                .statusCode(200)
                .body("unreadCount", equalTo(0))
                .body("messages.size()", equalTo(1)); // History persisted!

        given().cookie("BUSCAVET_SESSION", vetACookie)
                .when().get("/api/service-requests/" + req2 + "/messages")
                .then()
                .statusCode(200)
                .body("unreadCount", equalTo(1)); // Independent appointment still unread!

        given().cookie("BUSCAVET_SESSION", vetACookie)
                .when().get("/api/notifications")
                .then()
                .statusCode(200)
                .body("items.find { it.type == 'CHAT_MESSAGE' && it.referenceRequestId == " + req1 + " }.read", equalTo(true))
                .body("items.find { it.type == 'CHAT_MESSAGE' && it.referenceRequestId == " + req2 + " }.read", equalTo(false));

        // 7. History remains accessible to both participants even after completing the appointment
        given().cookie("BUSCAVET_SESSION", vetACookie)
                .contentType(ContentType.JSON).body(Map.of("reason", "Iniciando"))
                .when().patch("/api/service-requests/" + req1 + "/start")
                .then().statusCode(200);
        given().cookie("BUSCAVET_SESSION", vetACookie)
                .contentType(ContentType.JSON).body(Map.of("note", "Finalizado"))
                .when().patch("/api/service-requests/" + req1 + "/complete")
                .then().statusCode(200);

        given().cookie("BUSCAVET_SESSION", tutorACookie)
                .when().get("/api/service-requests/" + req1 + "/messages")
                .then()
                .statusCode(200)
                .body("canSend", equalTo(false))
                .body("messages.size()", equalTo(1))
                .body("messages[0].content", equalTo(sensitiveText1));

        given().cookie("BUSCAVET_SESSION", vetACookie)
                .when().get("/api/service-requests/" + req1 + "/messages")
                .then()
                .statusCode(200)
                .body("canSend", equalTo(false))
                .body("messages.size()", equalTo(1));

        // 8. Cancelled request BEFORE any vet accepted has canChat=false and rejects chat access (400)
        Number cancelledBeforeAcceptId = given()
                .cookie("BUSCAVET_SESSION", tutorACookie)
                .contentType(ContentType.JSON)
                .body(Map.ofEntries(
                        Map.entry("vetProfileId", vetAProfileId),
                        Map.entry("petName", "Pipoca"),
                        Map.entry("petSpecies", "CAT"),
                        Map.entry("specialty", "Clínica Geral"),
                        Map.entry("modality", "CLINIC"),
                        Map.entry("urgency", "IMMEDIATE"),
                        Map.entry("reason", "Cancelado antes do aceite")
                ))
                .when()
                .post("/api/service-requests")
                .then()
                .statusCode(201)
                .body("request.canChat", equalTo(false))
                .body("request.canSendChat", equalTo(false))
                .extract()
                .path("request.id");

        given()
                .cookie("BUSCAVET_SESSION", tutorACookie)
                .contentType(ContentType.JSON)
                .body(Map.of("reason", "Desisti antes do aceite"))
                .when()
                .patch("/api/service-requests/" + cancelledBeforeAcceptId.longValue() + "/cancel")
                .then()
                .statusCode(200)
                .body("request.status", equalTo("CANCELLED"))
                .body("request.canChat", equalTo(false))
                .body("request.canSendChat", equalTo(false));

        given()
                .cookie("BUSCAVET_SESSION", tutorACookie)
                .when()
                .get("/api/service-requests/" + cancelledBeforeAcceptId.longValue() + "/messages")
                .then()
                .statusCode(400);

        // 9. Tutor B and Vet B see ZERO requests/conversations belonging to Tutor A / Vet A
        given().cookie("BUSCAVET_SESSION", tutorBCookie)
                .when().get("/api/tutor/me/requests?bucket=conversations")
                .then()
                .statusCode(200)
                .body("items.size()", equalTo(0));

        given().cookie("BUSCAVET_SESSION", vetBCookie)
                .when().get("/api/vet-portal/me/requests?bucket=conversations")
                .then()
                .statusCode(200)
                .body("items.size()", equalTo(0));

        // 10. Notifications of Tutor A / Vet A cannot be marked read by Tutor B / Vet B (404)
        Number vetANotifId = given().cookie("BUSCAVET_SESSION", vetACookie)
                .when().get("/api/notifications")
                .then().statusCode(200)
                .extract().path("items[0].id");
        given().cookie("BUSCAVET_SESSION", vetBCookie)
                .when().patch("/api/notifications/" + vetANotifId.longValue() + "/read")
                .then().statusCode(404);
    }
}
