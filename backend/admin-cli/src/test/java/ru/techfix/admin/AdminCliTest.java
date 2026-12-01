package ru.techfix.admin;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Проверяет реальный HTTP-обмен и сценарий интерактивного меню без backend-процессов. */
class AdminCliTest {
    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> requestBody = new AtomicReference<>();
    private final AtomicReference<String> loginBody = new AtomicReference<>();

    @BeforeEach void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/api/v1/auth/login", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            loginBody.set(body);
            send(exchange, 200, body.contains("customer")
                    ? "{\"role\":\"CUSTOMER\",\"accessToken\":\"customer-token\"}"
                    : "{\"role\":\"STAFF\",\"accessToken\":\"staff-token\"}");
        });
        server.createContext("/api/v1/customers", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            send(exchange, 200, "[{\"id\":\"demo\",\"name\":\"Сергей Иванов\"}]");
        });
        server.createContext("/api/v1/requests/r1/status", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            send(exchange, 200, "{\"id\":\"r1\",\"status\":\"IN_PROGRESS\"}");
        });
        server.createContext("/api/v1/payments/invoices", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            send(exchange, 200, "{\"id\":\"invoice-1\",\"amountCents\":420000}");
        });
        server.start();
    }

    @AfterEach void stopServer() { server.stop(0); }

    @Test void staffLoginCarriesTokenAndSendsStructuredCommands() {
        AdminApi api = new AdminApi(baseUrl);
        assertEquals("demo", apiAfterLogin(api).path(0).path("id").asText());
        assertEquals("Bearer staff-token", authorization.get());
        assertEquals("IN_PROGRESS", api.changeStatus("r1", "IN_PROGRESS").path("status").asText());
        assertTrue(requestBody.get().contains("\"status\":\"IN_PROGRESS\""));
        assertEquals(420000, api.createInvoice("r1", "demo", 400000, 20000)
                .path("amountCents").asLong());
        assertTrue(requestBody.get().contains("\"partsCents\":20000"));
    }

    private tools.jackson.databind.JsonNode apiAfterLogin(AdminApi api) {
        api.login("staff", "secret-pass");
        return api.customers();
    }

    @Test void customerRoleCannotOpenAdminSession() {
        AdminApi api = new AdminApi(baseUrl);
        AdminApi.ApiException error = assertThrows(AdminApi.ApiException.class,
                () -> api.login("customer", "secret-pass"));
        assertEquals(403, error.status());
        assertThrows(IllegalStateException.class, api::customers);
    }

    @Test void interactiveMenuListsCustomersAndExits() {
        AdminApi api = new AdminApi(baseUrl);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        AdminConsole console = new AdminConsole(api,
                new BufferedReader(new StringReader("\nsecret-pass\n1\n0\n")),
                new PrintStream(bytes, true, StandardCharsets.UTF_8), null);
        console.run();
        String output = bytes.toString(StandardCharsets.UTF_8);
        assertTrue(output.contains("Сергей Иванов"));
        assertTrue(output.contains("До свидания"));
        assertTrue(loginBody.get().contains("staff"));
    }

    @Test void rublesConvertToExactKopecks() {
        assertEquals(420000, AdminConsole.moneyCents("4 200,00".replace(" ", ""), false));
        assertEquals(0, AdminConsole.moneyCents("0", true));
        assertThrows(IllegalArgumentException.class, () -> AdminConsole.moneyCents("0", false));
        assertThrows(IllegalArgumentException.class, () -> AdminConsole.moneyCents("1.001", false));
    }

    private static void send(HttpExchange exchange, int status, String body) throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var output = exchange.getResponseBody()) { output.write(bytes); }
    }
}
