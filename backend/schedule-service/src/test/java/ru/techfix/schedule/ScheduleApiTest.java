package ru.techfix.schedule;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import ru.techfix.security.TokenCodec;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:schedule-test;DB_CLOSE_DELAY=-1")
class ScheduleApiTest {
    @Autowired Environment environment;
    private final HttpClient client = HttpClient.newHttpClient();
    private final String token = new TokenCodec("local-development-secret-change-before-deployment")
            .issue("request-service", TokenCodec.Role.SERVICE, 300);

    @Test void reservesOnceAndReleasesSlot() throws Exception {
        String date = LocalDate.now(ZoneId.of("Europe/Moscow")).plusDays(2).toString();
        String at = date + "T11:00:00+03:00";
        String body = "{\"requestId\":\"r1\",\"branchId\":\"lenina\",\"visitAt\":\"" + at + "\"}";
        assertEquals(201, post(body, token).statusCode());
        assertEquals(409, post(body.replace("r1", "r2"), token).statusCode());
        assertEquals(200, post(body, token).statusCode());
        HttpResponse<String> slots = get("/api/v1/schedule/slots?branchId=lenina&date=" + date);
        assertEquals(200, slots.statusCode());
        assertTrue(slots.body().contains("\"available\":false"));
        assertEquals(204, client.send(HttpRequest.newBuilder(uri("/api/v1/schedule/reservations/r1"))
                .header("Authorization", "Bearer " + token).DELETE().build(),
                HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(201, post(body.replace("r1", "r2"), token).statusCode());
    }

    @Test void rejectsUnauthenticatedAndUnsupportedTime() throws Exception {
        String date = LocalDate.now(ZoneId.of("Europe/Moscow")).plusDays(2).toString();
        String body = "{\"requestId\":\"bad\",\"branchId\":\"lenina\",\"visitAt\":\""
                + date + "T12:00:00+03:00\"}";
        assertEquals(401, post(body, null).statusCode());
        assertEquals(400, post(body, token).statusCode());
    }

    private HttpResponse<String> post(String body, String bearer) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri("/api/v1/schedule/reservations"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (bearer != null) request.header("Authorization", "Bearer " + bearer);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
    private HttpResponse<String> get(String path) throws Exception {
        return client.send(HttpRequest.newBuilder(uri(path)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }
    private URI uri(String path) { return URI.create("http://localhost:"
            + environment.getProperty("local.server.port") + path); }
}
