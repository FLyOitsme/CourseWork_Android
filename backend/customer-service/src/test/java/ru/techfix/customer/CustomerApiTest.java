package ru.techfix.customer;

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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:customer-test;DB_CLOSE_DELAY=-1")
class CustomerApiTest {
    @Autowired Environment environment;
    private final HttpClient client = HttpClient.newHttpClient();
    private final TokenCodec tokens = new TokenCodec("local-development-secret-change-before-deployment");

    @Test void demoProfileRequiresOwnerOrStaff() throws Exception {
        assertEquals(401, get("/api/v1/customers/demo", null).statusCode());
        assertEquals(403, get("/api/v1/customers/demo", token("other", TokenCodec.Role.CUSTOMER)).statusCode());
        HttpResponse<String> own = get("/api/v1/customers/demo", token("demo", TokenCodec.Role.CUSTOMER));
        assertEquals(200, own.statusCode());
        assertTrue(own.body().contains("Сергей Иванов"));
        assertEquals(200, get("/api/v1/customers/demo/devices/mac",
                token("staff", TokenCodec.Role.STAFF)).statusCode());
    }

    @Test void cannotReadAnotherCustomersDevice() throws Exception {
        assertEquals(403, get("/api/v1/customers/demo/devices/mac",
                token("other", TokenCodec.Role.CUSTOMER)).statusCode());
        assertEquals(404, get("/api/v1/customers/demo/devices/unknown",
                token("demo", TokenCodec.Role.CUSTOMER)).statusCode());
    }

    @Test void onlyStaffCanListAllCustomers() throws Exception {
        assertEquals(401, get("/api/v1/customers", null).statusCode());
        assertEquals(403, get("/api/v1/customers", token("demo", TokenCodec.Role.CUSTOMER)).statusCode());
        HttpResponse<String> response = get("/api/v1/customers", token("staff", TokenCodec.Role.STAFF));
        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains("Сергей Иванов"));
    }

    @Test void ownerCanAddDeviceAndSeeItInList() throws Exception {
        String path = "/api/v1/customers/demo/devices";
        String body = "{\"model\":\"Pixel 9\",\"serial\":\"PX-123\",\"primary\":false}";
        assertEquals(403, post(path, body, token("other", TokenCodec.Role.CUSTOMER)).statusCode());
        HttpResponse<String> created = post(path, body, token("demo", TokenCodec.Role.CUSTOMER));
        assertEquals(201, created.statusCode());
        assertTrue(created.body().contains("Pixel 9"));
        assertTrue(get(path, token("demo", TokenCodec.Role.CUSTOMER)).body().contains("PX-123"));
        HttpResponse<String> withoutSerial = post(path, "{\"model\":\"Tablet\"}",
                token("demo", TokenCodec.Role.CUSTOMER));
        assertEquals(201, withoutSerial.statusCode());
        assertTrue(withoutSerial.body().contains("\"serial\":\"\""));
        assertEquals(400, post(path, "{\"model\":\"\",\"serial\":\"PX-456\"}",
                token("demo", TokenCodec.Role.CUSTOMER)).statusCode());
    }

    private HttpResponse<String> post(String path, String body, String token) throws Exception {
        return client.send(HttpRequest.newBuilder(uri(path))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri(path)).GET();
        if (token != null) request.header("Authorization", "Bearer " + token);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
    private String token(String id, TokenCodec.Role role) { return tokens.issue(id, role, 60); }
    private URI uri(String path) {
        return URI.create("http://localhost:" + environment.getProperty("local.server.port") + path);
    }
}
