package ru.techfix.payment;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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
        properties = "spring.datasource.url=jdbc:h2:mem:payment-test;DB_CLOSE_DELAY=-1")
class PaymentApiTest {
    @Autowired Environment environment;
    @MockitoBean RequestLookup requests;
    @MockitoBean PaymentProvider provider;
    private final HttpClient client = HttpClient.newHttpClient();
    private final TokenCodec tokens = new TokenCodec("local-development-secret-change-before-deployment");

    @Test void onlyStaffCanInvoiceAndOwnerCanPayOnce() throws Exception {
        when(requests.get("r1")).thenReturn(new RequestLookup.RequestRef("r1", "demo", "DONE"));
        String body = "{\"requestId\":\"r1\",\"customerId\":\"demo\","
                + "\"laborCents\":400000,\"partsCents\":20000}";
        assertEquals(403, post("/api/v1/payments/invoices", body,
                token("demo", TokenCodec.Role.CUSTOMER)).statusCode());
        HttpResponse<String> created = post("/api/v1/payments/invoices", body,
                token("staff", TokenCodec.Role.STAFF));
        assertEquals(200, created.statusCode());
        assertTrue(created.body().contains("\"amountCents\":420000"));
        Matcher matcher = Pattern.compile("\\\"id\\\":\\\"([^\\\"]+)").matcher(created.body());
        assertTrue(matcher.find());
        String id = matcher.group(1);
        assertEquals(403, post("/api/v1/payments/invoices/" + id + "/pay", "",
                token("other", TokenCodec.Role.CUSTOMER)).statusCode());
        when(provider.charge(id, 420000)).thenReturn("provider-1");
        assertEquals(200, post("/api/v1/payments/invoices/" + id + "/pay", "",
                token("demo", TokenCodec.Role.CUSTOMER)).statusCode());
        assertEquals(200, post("/api/v1/payments/invoices/" + id + "/pay", "",
                token("demo", TokenCodec.Role.CUSTOMER)).statusCode());
        verify(provider, times(1)).charge(id, 420000);
        assertEquals(409, post("/api/v1/payments/invoices", body,
                token("staff", TokenCodec.Role.STAFF)).statusCode());
    }

    private HttpResponse<String> post(String path, String body, String token) throws Exception {
        return client.send(HttpRequest.newBuilder(uri(path)).header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
    private String token(String id, TokenCodec.Role role) { return tokens.issue(id, role, 300); }
    private URI uri(String path) { return URI.create("http://localhost:"
            + environment.getProperty("local.server.port") + path); }
}
