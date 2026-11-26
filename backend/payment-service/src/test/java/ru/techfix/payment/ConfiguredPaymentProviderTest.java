package ru.techfix.payment;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class ConfiguredPaymentProviderTest {
    @Test void localModeDoesNotCallExternalProvider() {
        assertEquals("local-invoice-1", new ConfiguredPaymentProvider("", "")
                .charge("invoice-1", 420000));
    }

    @Test void sendsIdempotentChargeAndRequiresConfirmedResponse() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/charge", exchange -> {
            assertEquals("invoice-1", exchange.getRequestHeaders().getFirst("Idempotency-Key"));
            assertEquals("key-1", exchange.getRequestHeaders().getFirst("X-Api-Key"));
            assertTrue(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)
                    .contains("\"amountCents\":420000"));
            byte[] body = "{\"status\":\"PAID\",\"reference\":\"external-1\"}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            ConfiguredPaymentProvider provider = new ConfiguredPaymentProvider(
                    "http://localhost:" + server.getAddress().getPort() + "/charge", "key-1");
            assertEquals("external-1", provider.charge("invoice-1", 420000));
        } finally { server.stop(0); }
        assertThrows(ResponseStatusException.class, () ->
                new ConfiguredPaymentProvider("http://localhost:1", "")
                        .charge("invoice-1", 420000));
    }
}
