package ru.techfix.request;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.OffsetDateTime;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import ru.techfix.security.TokenCodec;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.datasource.url=jdbc:h2:mem:request-test;DB_CLOSE_DELAY=-1",
                "techfix.outbox-delay-ms=3600000"})
class RepairRequestApiTest {
    @Autowired Environment environment;
    @Autowired RequestOutboxRepository outbox;
    @Autowired RepairRequestRepository requests;
    @MockitoBean ReferenceClient references;
    @MockitoBean ScheduleClient schedule;
    private final HttpClient client = HttpClient.newHttpClient();
    private final TokenCodec tokens = new TokenCodec("local-development-secret-change-before-deployment");

    @Test void createsRequestAndEnforcesOwnershipAndStatusTransitions() throws Exception {
        when(references.requireDevice("demo", "mac"))
                .thenReturn(new ReferenceClient.DeviceRef("mac", "MacBook"));
        when(references.requireService("battery"))
                .thenReturn(new ReferenceClient.ServiceRef("battery", "Замена аккумулятора"));
        when(references.requireBranch("lenina"))
                .thenReturn(new ReferenceClient.BranchRef("lenina", "Филиал"));
        String at = OffsetDateTime.now().plusDays(2).toString();
        String body = "{\"customerId\":\"demo\",\"deviceId\":\"mac\",\"serviceId\":\"battery\","
                + "\"branchId\":\"lenina\",\"visitAt\":\"" + at + "\"}";
        assertEquals(403, post("/api/v1/requests", body,
                token("other", TokenCodec.Role.CUSTOMER)).statusCode());
        HttpResponse<String> created = post("/api/v1/requests", body,
                token("demo", TokenCodec.Role.CUSTOMER));
        assertEquals(201, created.statusCode());
        Matcher matcher = Pattern.compile("\\\"id\\\":\\\"([^\\\"]+)").matcher(created.body());
        assertTrue(matcher.find());
        String id = matcher.group(1);
        RepairRequestEntity stored = requests.findByPublicId(id).orElseThrow();
        assertNotNull(stored.internalId);
        assertNotEquals(stored.internalId.toString(), id);
        assertFalse(created.body().contains("\"internalId\""));
        assertEquals(403, get("/api/v1/requests/all", token("demo", TokenCodec.Role.CUSTOMER)).statusCode());
        HttpResponse<String> all = get("/api/v1/requests/all", token("staff", TokenCodec.Role.STAFF));
        assertEquals(200, all.statusCode());
        assertTrue(all.body().contains(id));
        verify(schedule).reserve(eq(id), eq("lenina"), any());
        assertEquals(1, outbox.count());
        assertEquals(404, get("/api/v1/requests/" + id,
                token("other", TokenCodec.Role.CUSTOMER)).statusCode());
        assertEquals(401, get("/api/v1/requests/unknown", null).statusCode());
        assertEquals(403, patch(id, "IN_PROGRESS", token("demo", TokenCodec.Role.CUSTOMER)).statusCode());
        assertEquals(409, patch(id, "DONE", token("staff", TokenCodec.Role.STAFF)).statusCode());
        assertEquals(200, patch(id, "IN_PROGRESS", token("staff", TokenCodec.Role.STAFF)).statusCode());
        assertEquals(200, patch(id, "DONE", token("staff", TokenCodec.Role.STAFF)).statusCode());
        assertEquals(409, patch(id, "CANCELLED", token("staff", TokenCodec.Role.STAFF)).statusCode());
        assertEquals(3, outbox.count());
    }

    private HttpResponse<String> post(String path, String body, String token) throws Exception {
        return client.send(HttpRequest.newBuilder(uri(path)).header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
    private HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri(path));
        if (token != null) request.header("Authorization", "Bearer " + token);
        return client.send(request.GET().build(), HttpResponse.BodyHandlers.ofString());
    }
    private HttpResponse<String> patch(String id, String status, String token) throws Exception {
        return client.send(HttpRequest.newBuilder(uri("/api/v1/requests/" + id + "/status"))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString("{\"status\":\"" + status + "\"}"))
                .build(), HttpResponse.BodyHandlers.ofString());
    }
    private String token(String id, TokenCodec.Role role) { return tokens.issue(id, role, 300); }
    private URI uri(String path) { return URI.create("http://localhost:"
            + environment.getProperty("local.server.port") + path); }
}
