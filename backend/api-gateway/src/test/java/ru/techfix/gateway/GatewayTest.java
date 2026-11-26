package ru.techfix.gateway;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class GatewayTest {
    @Test void forwardsRequestAndAuthorizationToSelectedService() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/api/v1/customers/demo", exchange -> {
            assertEquals("Bearer test-token", exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] body = "{\"id\":\"demo\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            String url = "http://localhost:" + server.getAddress().getPort();
            GatewayController gateway = new GatewayController(url, url, url, url, url, url, url);
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/customers/demo");
            request.addHeader("Authorization", "Bearer test-token");
            var response = gateway.forward(request);
            assertEquals(200, response.getStatusCode().value());
            assertEquals("{\"id\":\"demo\"}", new String(response.getBody(), StandardCharsets.UTF_8));
            assertEquals("application/json", response.getHeaders().getFirst("Content-Type"));
        } finally { server.stop(0); }
    }

    @Test void rejectsUnknownRoute() {
        GatewayController gateway = new GatewayController("http://localhost:1", "http://localhost:1",
                "http://localhost:1", "http://localhost:1", "http://localhost:1",
                "http://localhost:1", "http://localhost:1");
        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> gateway.forward(new MockHttpServletRequest("GET", "/api/v1/unknown")));
        assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
    }
}
