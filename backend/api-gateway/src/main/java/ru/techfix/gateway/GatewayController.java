package ru.techfix.gateway;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Направляет запросы API в соответствующие backend-сервисы. */
@RestController
public class GatewayController {
    private final Map<String, String> targets;
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3)).build();

    /** Создаёт фиксированную таблицу маршрутов по первому сегменту API-пути. */
    GatewayController(@Value("${techfix.auth-url}") String auth,
            @Value("${techfix.customer-url}") String customer,
            @Value("${techfix.catalog-url}") String catalog,
            @Value("${techfix.request-url}") String request,
            @Value("${techfix.schedule-url}") String schedule,
            @Value("${techfix.notification-url}") String notification,
            @Value("${techfix.payment-url}") String payment) {
        targets = Map.of("auth", auth, "customers", customer, "services", catalog,
                "branches", catalog, "requests", request, "schedule", schedule,
                "notifications", notification, "payments", payment);
    }

    /**
     * Передаёт метод, тело и заголовок авторизации в выбранный сервис.
     * @param incoming входящий HTTP-запрос
     * @return статус, тело и значимые заголовки ответа сервиса
     */
    @RequestMapping("/api/v1/**")
    ResponseEntity<byte[]> forward(HttpServletRequest incoming) {
        String path = incoming.getRequestURI();
        String[] sections = path.split("/");
        if (sections.length < 4 || !targets.containsKey(sections[3]))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        String base = targets.get(sections[3]).replaceAll("/+$", "");
        String target = base + path + (incoming.getQueryString() == null ? "" : "?" + incoming.getQueryString());
        try {
            byte[] body = incoming.getInputStream().readAllBytes();
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(target))
                    .timeout(Duration.ofSeconds(8))
                    .method(incoming.getMethod(), HttpRequest.BodyPublishers.ofByteArray(body));
            String authorization = incoming.getHeader(HttpHeaders.AUTHORIZATION);
            if (authorization != null) request.header(HttpHeaders.AUTHORIZATION, authorization);
            String contentType = incoming.getContentType();
            if (contentType != null) request.header(HttpHeaders.CONTENT_TYPE, contentType);
            HttpResponse<byte[]> response = client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
            ResponseEntity.BodyBuilder result = ResponseEntity.status(response.statusCode());
            response.headers().firstValue(HttpHeaders.CONTENT_TYPE)
                    .ifPresent(value -> result.header(HttpHeaders.CONTENT_TYPE, value));
            response.headers().firstValue(HttpHeaders.LOCATION)
                    .ifPresent(value -> result.header(HttpHeaders.LOCATION, value));
            return result.body(response.body());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Gateway interrupted", error);
        } catch (IOException | IllegalArgumentException error) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Service unavailable", error);
        }
    }
}
