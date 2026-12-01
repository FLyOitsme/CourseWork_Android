package ru.techfix.gateway;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import static org.junit.jupiter.api.Assertions.*;

/** Проверяет, что административная страница доступна на gateway с защитными заголовками. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AdminPageTest {
    @Autowired Environment environment;

    /** HTML, JavaScript и перенаправление доступны без нового сетевого сервиса. */
    @Test void servesAdminAssetsWithBrowserProtection() throws Exception {
        String base = "http://localhost:" + environment.getProperty("local.server.port");
        HttpClient client = HttpClient.newHttpClient();
        HttpResponse<String> index = client.send(HttpRequest.newBuilder(URI.create(base + "/admin/index.html"))
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, index.statusCode());
        assertTrue(index.body().contains("Панель сотрудника"));
        assertTrue(index.headers().firstValue("Content-Security-Policy").orElse("").contains("script-src 'self'"));
        assertEquals("no-store", index.headers().firstValue("Cache-Control").orElse(""));
        HttpResponse<String> script = client.send(HttpRequest.newBuilder(URI.create(base + "/admin/app.js"))
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, script.statusCode());
        assertTrue(script.body().contains("auth/login"));
        HttpResponse<String> redirect = client.send(HttpRequest.newBuilder(URI.create(base + "/admin"))
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(302, redirect.statusCode());
        assertTrue(redirect.headers().firstValue("Location").orElse("").endsWith("/admin/index.html"));
    }
}
