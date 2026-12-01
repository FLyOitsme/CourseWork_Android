package ru.techfix.notification;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import ru.techfix.security.TokenCodec;
import static org.junit.jupiter.api.Assertions.*;

/** Проверяет административный пробный вызов при включённой внешней доставке. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.datasource.url=jdbc:h2:mem:notification-webhook-test;DB_CLOSE_DELAY=-1",
                "techfix.webhook-url=http://localhost:1/hook",
                "techfix.webhook-key=0123456789abcdef0123456789abcdef",
                "techfix.dispatch-delay-ms=3600000"})
class NotificationWebhookApiTest {
    @Autowired Environment environment;
    @Autowired NotificationRepository repository;

    /** Сотрудник видит активную настройку и может создать событие без внутреннего ID БД. */
    @Test void staffCreatesTestEvent() throws Exception {
        String base = "http://localhost:" + environment.getProperty("local.server.port");
        String token = new TokenCodec("local-development-secret-change-before-deployment")
                .issue("staff", TokenCodec.Role.STAFF, 300);
        HttpClient client = HttpClient.newHttpClient();
        HttpResponse<String> status = client.send(HttpRequest.newBuilder(URI.create(base + "/api/v1/notifications/webhook"))
                .header("Authorization", "Bearer " + token).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, status.statusCode());
        assertTrue(status.body().contains("\"configured\":true"));
        assertFalse(status.body().contains("localhost:1"));
        HttpResponse<String> event = client.send(HttpRequest.newBuilder(URI.create(base + "/api/v1/notifications/webhook/test"))
                .header("Authorization", "Bearer " + token).POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, event.statusCode());
        assertTrue(event.body().contains("WEBHOOK_TEST"));
        assertFalse(event.body().contains("internalId"));
        assertEquals(1, repository.count());
    }
}
