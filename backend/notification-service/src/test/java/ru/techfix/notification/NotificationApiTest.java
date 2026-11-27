package ru.techfix.notification;

import java.net.URI;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.OffsetDateTime;
import java.util.concurrent.atomic.AtomicInteger;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import ru.techfix.security.TokenCodec;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.datasource.url=jdbc:h2:mem:notification-test;DB_CLOSE_DELAY=-1",
                "techfix.dispatch-delay-ms=3600000"})
class NotificationApiTest {
    @Autowired Environment environment;
    @Autowired NotificationRepository repository;
    @Autowired NotificationDispatcher dispatcher;
    private final HttpClient client = HttpClient.newHttpClient();
    private final TokenCodec tokens = new TokenCodec("local-development-secret-change-before-deployment");

    @BeforeEach void clearNotifications() { repository.deleteAll(); }

    @Test void queueIsIdempotentAndDeliveredToLocalInbox() throws Exception {
        String body = "{\"id\":\"event-1\",\"customerId\":\"demo\",\"requestId\":\"r1\","
                + "\"type\":\"CONFIRMED\",\"message\":\"Запись подтверждена\"}";
        assertEquals(200, post(body, token("request-service", TokenCodec.Role.SERVICE)).statusCode());
        assertEquals(200, post(body, token("request-service", TokenCodec.Role.SERVICE)).statusCode());
        assertEquals(1, repository.count());
        assertEquals(403, get("/api/v1/notifications?customerId=demo",
                token("other", TokenCodec.Role.CUSTOMER)).statusCode());
        dispatcher.dispatch();
        Notification stored = repository.findByEventId("event-1").orElseThrow();
        assertEquals(DeliveryStatus.DELIVERED, stored.status);
        assertNotNull(stored.internalId);
        HttpResponse<String> inbox = get("/api/v1/notifications?customerId=demo",
                token("demo", TokenCodec.Role.CUSTOMER));
        assertEquals(200, inbox.statusCode());
        assertTrue(inbox.body().contains("Запись подтверждена"));
        assertFalse(inbox.body().contains("\"internalId\""));
    }

    @Test void failedWebhookDeliveryIsRetried() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpServer webhook = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        webhook.createContext("/deliver", exchange -> {
            int status = calls.incrementAndGet() == 1 ? 500 : 200;
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        webhook.start();
        try {
            String url = "http://localhost:" + webhook.getAddress().getPort() + "/deliver";
            NotificationDispatcher retrying = new NotificationDispatcher(repository, url, "test-key");
            repository.save(new Notification("retry-event", "demo", "r2", "DONE", "Готово"));
            retrying.dispatch();
            Notification failed = repository.findByEventId("retry-event").orElseThrow();
            assertEquals(DeliveryStatus.PENDING, failed.status);
            assertEquals(1, failed.attempts);
            failed.nextAttemptAt = OffsetDateTime.now().minusSeconds(1);
            repository.save(failed);
            retrying.dispatch();
            assertEquals(DeliveryStatus.DELIVERED,
                    repository.findByEventId("retry-event").orElseThrow().status);
            assertEquals(2, calls.get());
        } finally { webhook.stop(0); }
    }

    private HttpResponse<String> post(String body, String token) throws Exception {
        return client.send(HttpRequest.newBuilder(uri("/api/v1/notifications"))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
    private HttpResponse<String> get(String path, String token) throws Exception {
        return client.send(HttpRequest.newBuilder(uri(path)).header("Authorization", "Bearer " + token)
                .GET().build(), HttpResponse.BodyHandlers.ofString());
    }
    private String token(String id, TokenCodec.Role role) { return tokens.issue(id, role, 300); }
    private URI uri(String path) { return URI.create("http://localhost:"
            + environment.getProperty("local.server.port") + path); }
}
