package ru.techfix.notification;

import java.net.URI;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.Instant;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.data.domain.PageRequest;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import ru.techfix.security.TokenCodec;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.datasource.url=jdbc:h2:mem:notification-test;DB_CLOSE_DELAY=-1",
                "techfix.dispatch-delay-ms=3600000"})
class NotificationApiTest {
    @Autowired Environment environment;
    @Autowired NotificationRepository repository;
    @Autowired NotificationDispatcher dispatcher;
    @Autowired ObjectMapper mapper;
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
        assertEquals(403, get("/api/v1/notifications/delivery",
                token("demo", TokenCodec.Role.CUSTOMER)).statusCode());
        assertEquals(200, get("/api/v1/notifications/delivery",
                token("staff", TokenCodec.Role.STAFF)).statusCode());
    }

    @Test void reusedEventIdCannotChangeMessage() throws Exception {
        String first = "{\"id\":\"same\",\"customerId\":\"demo\",\"requestId\":\"r1\",\"type\":\"DONE\",\"message\":\"A\"}";
        assertEquals(200, post(first, token("request-service", TokenCodec.Role.SERVICE)).statusCode());
        assertEquals(409, post(first.replace("\"A\"", "\"B\""),
                token("request-service", TokenCodec.Role.SERVICE)).statusCode());
    }

    @Test void webhookConfigurationAndTestRequireStaff() throws Exception {
        assertEquals(403, get("/api/v1/notifications/webhook",
                token("demo", TokenCodec.Role.CUSTOMER)).statusCode());
        assertEquals(403, postAt("/api/v1/notifications/webhook/test", "",
                token("demo", TokenCodec.Role.CUSTOMER)).statusCode());
        HttpResponse<String> status = get("/api/v1/notifications/webhook",
                token("staff", TokenCodec.Role.STAFF));
        assertEquals(200, status.statusCode());
        assertTrue(status.body().contains("\"configured\":false"));
        assertFalse(status.body().contains("webhook-key"));
        assertEquals(409, postAt("/api/v1/notifications/webhook/test", "",
                token("staff", TokenCodec.Role.STAFF)).statusCode());
        assertThrows(IllegalArgumentException.class,
                () -> new NotificationDispatcher(repository, "https://example.org/hook", "short", mapper));
    }

    @Test void claimCannotBeTakenTwiceAndOldWorkerCannotCompleteNewClaim() {
        Notification item = repository.saveAndFlush(new Notification("claim-event", "demo", "r4", "DONE", "OK"));
        OffsetDateTime now = OffsetDateTime.now();
        assertEquals(1, repository.claim(item.internalId, "worker-1", now, now.plusSeconds(30)));
        assertEquals(0, repository.claim(item.internalId, "worker-2", now, now.plusSeconds(30)));
        assertEquals(0, repository.delivered(item.internalId, "worker-2", now));
        assertEquals(1, repository.delivered(item.internalId, "worker-1", now));
        assertTrue(repository.findReady(now, PageRequest.of(0, 10)).isEmpty());
    }

    @Test void failedWebhookDeliveryIsRetried() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<String> capturedId = new AtomicReference<>();
        String key = "0123456789abcdef0123456789abcdef";
        HttpServer webhook = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        webhook.createContext("/deliver", exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            String stamp = exchange.getRequestHeaders().getFirst("X-TechFix-Timestamp");
            String signed = exchange.getRequestHeaders().getFirst("X-TechFix-Signature");
            capturedId.set(exchange.getRequestHeaders().getFirst("X-TechFix-Event-Id"));
            assertNull(exchange.getRequestHeaders().getFirst("X-Webhook-Key"));
            assertTrue(Math.abs(Instant.now().getEpochSecond() - Long.parseLong(stamp)) < 300);
            assertTrue(MessageDigest.isEqual(("sha256=" + signature(key, stamp, body)).getBytes(StandardCharsets.US_ASCII),
                    signed.getBytes(StandardCharsets.US_ASCII)));
            assertTrue(new String(body, StandardCharsets.UTF_8).contains("\"id\":\"retry-event\""));
            int status = calls.incrementAndGet() == 1 ? 500 : 200;
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        webhook.start();
        try {
            String url = "http://localhost:" + webhook.getAddress().getPort() + "/deliver";
            NotificationDispatcher retrying = new NotificationDispatcher(repository, url, key, mapper);
            repository.save(new Notification("retry-event", "demo", "r2", "DONE", "Готово"));
            retrying.dispatch();
            Notification failed = repository.findByEventId("retry-event").orElseThrow();
            assertEquals(DeliveryStatus.PENDING, failed.status);
            assertEquals(1, failed.attempts);
            assertEquals("HTTP 500", failed.lastError);
            failed.nextAttemptAt = OffsetDateTime.now().minusSeconds(1);
            repository.save(failed);
            retrying.dispatch();
            assertEquals(DeliveryStatus.DELIVERED,
                    repository.findByEventId("retry-event").orElseThrow().status);
            assertEquals(2, calls.get());
            assertEquals("retry-event", capturedId.get());
            assertNotNull(repository.findByEventId("retry-event").orElseThrow().deliveredAt);
        } finally { webhook.stop(0); }
    }

    @Test void staffCanInspectAndRetryFailedEventWithoutDatabaseId() throws Exception {
        Notification item = new Notification("failed-event", "demo", "r3", "DONE", "Завершено");
        item.status = DeliveryStatus.FAILED;
        item.attempts = 8;
        repository.saveAndFlush(item);
        String staff = token("staff", TokenCodec.Role.STAFF);
        assertEquals(403, postAt("/api/v1/notifications/failed-event/retry", "", token("demo", TokenCodec.Role.CUSTOMER)).statusCode());
        HttpResponse<String> list = get("/api/v1/notifications/delivery", staff);
        assertTrue(list.body().contains("failed-event"));
        assertFalse(list.body().contains("internalId"));
        assertFalse(list.body().contains("claimToken"));
        assertEquals(200, postAt("/api/v1/notifications/failed-event/retry", "", staff).statusCode());
        Notification retried = repository.findByEventId("failed-event").orElseThrow();
        assertEquals(DeliveryStatus.PENDING, retried.status);
        assertEquals(0, retried.attempts);
    }

    private static String signature(String key, String stamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update(stamp.getBytes(StandardCharsets.US_ASCII));
            mac.update((byte) '.');
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (Exception error) { throw new AssertionError(error); }
    }

    private HttpResponse<String> post(String body, String token) throws Exception {
        return postAt("/api/v1/notifications", body, token);
    }
    private HttpResponse<String> postAt(String path, String body, String token) throws Exception {
        return client.send(HttpRequest.newBuilder(uri(path))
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
