package ru.techfix.admin;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Objects;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * HTTP-адаптер административной консоли к публичному API через gateway.
 * Компонент хранит только токен текущего сеанса, не читает БД и не создаёт
 * служебные токены: все операции выполняются с ролью авторизованного STAFF.
 */
final class AdminApi {
    private final String baseUrl;
    private final HttpClient client;
    private final ObjectMapper mapper = new ObjectMapper();
    private String token;

    /**
     * Проверяет адрес gateway и настраивает сетевые таймауты.
     * @param baseUrl HTTP- или HTTPS-адрес gateway без API-пути
     */
    AdminApi(String baseUrl) {
        String normalized = Objects.requireNonNull(baseUrl, "baseUrl").strip().replaceAll("/+$", "");
        URI uri = URI.create(normalized);
        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || (uri.getPath() != null && !uri.getPath().isEmpty()))
            throw new IllegalArgumentException("Укажите HTTP(S)-адрес gateway, например http://localhost:8079");
        this.baseUrl = normalized;
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    }

    /**
     * Выполняет вход и принимает сеанс только для роли сотрудника.
     * @param phone логин сотрудника, обычно {@code staff}
     * @param password пароль сотрудника
     */
    void login(String phone, String password) {
        token = null;
        ObjectNode body = mapper.createObjectNode().put("phone", phone).put("password", password);
        JsonNode response = exchange("POST", "/api/v1/auth/login", body, false);
        if (!"STAFF".equals(response.path("role").asText()))
            throw new ApiException(403, "Для консоли требуется учётная запись сотрудника (STAFF)");
        String received = response.path("accessToken").asText("");
        if (received.isBlank()) throw new IllegalStateException("Сервис входа не вернул токен");
        token = received;
    }

    JsonNode customers() { return get("/api/v1/customers"); }
    JsonNode customer(String id) { return get("/api/v1/customers/" + segment(id)); }
    JsonNode devices(String customerId) { return get("/api/v1/customers/" + segment(customerId) + "/devices"); }
    JsonNode services() { return get("/api/v1/services"); }
    JsonNode branches() { return get("/api/v1/branches"); }
    JsonNode slots(String branchId, LocalDate date) {
        return get("/api/v1/schedule/slots?branchId=" + query(branchId) + "&date=" + date);
    }
    JsonNode requests() { return get("/api/v1/requests/all"); }
    JsonNode request(String id) { return get("/api/v1/requests/" + segment(id)); }
    JsonNode invoices() { return get("/api/v1/payments/invoices"); }
    JsonNode invoice(String id) { return get("/api/v1/payments/invoices/" + segment(id)); }
    JsonNode notifications(String customerId) {
        return get("/api/v1/notifications?customerId=" + query(customerId));
    }

    /** Обновляет статус заявки через защищённый маршрут сотрудника. */
    JsonNode changeStatus(String requestId, String status) {
        ObjectNode body = mapper.createObjectNode().put("status", status);
        return exchange("PATCH", "/api/v1/requests/" + segment(requestId) + "/status", body, true);
    }

    /** Создаёт счёт на завершённую заявку с суммами в копейках. */
    JsonNode createInvoice(String requestId, String customerId, long laborCents, long partsCents) {
        ObjectNode body = mapper.createObjectNode().put("requestId", requestId)
                .put("customerId", customerId).put("laborCents", laborCents).put("partsCents", partsCents);
        return exchange("POST", "/api/v1/payments/invoices", body, true);
    }

    /** Инициирует оплату существующего счёта после подтверждения в меню. */
    JsonNode payInvoice(String id) {
        return exchange("POST", "/api/v1/payments/invoices/" + segment(id) + "/pay", null, true);
    }

    private JsonNode get(String path) { return exchange("GET", path, null, true); }

    /**
     * Выполняет запрос, передаёт токен и переводит HTTP-ошибку в читаемое исключение.
     * Пароль и токен никогда не добавляются в текст исключения.
     */
    private JsonNode exchange(String method, String path, JsonNode body, boolean authenticated) {
        if (authenticated && token == null) throw new IllegalStateException("Сначала выполните вход");
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(8));
        if (authenticated) request.header("Authorization", "Bearer " + token);
        String json;
        try { json = body == null ? null : mapper.writeValueAsString(body); }
        catch (Exception error) { throw new IllegalStateException("Не удалось сформировать JSON", error); }
        if (json != null) request.header("Content-Type", "application/json");
        request.method(method, json == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
        HttpResponse<String> response;
        try { response = client.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)); }
        catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("HTTP-запрос прерван", error);
        } catch (IOException error) { throw new IllegalStateException("Gateway недоступен: " + error.getMessage(), error); }
        if (response.statusCode() >= 400)
            throw new ApiException(response.statusCode(), errorMessage(response.body()));
        if (response.body().isBlank()) return mapper.nullNode();
        try { return mapper.readTree(response.body()); }
        catch (Exception error) { throw new IllegalStateException("Сервис вернул неверный JSON", error); }
    }

    private String errorMessage(String body) {
        try {
            JsonNode error = mapper.readTree(body);
            for (String field : new String[] {"detail", "message", "error", "title"}) {
                String value = error.path(field).asText("");
                if (!value.isBlank()) return value;
            }
        } catch (Exception ignored) { /* Пустое или не-JSON тело: достаточно HTTP-кода. */ }
        return "Запрос отклонён сервисом";
    }

    private static String segment(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_-]+"))
            throw new IllegalArgumentException("ID должен содержать только буквы, цифры, '-' или '_'");
        return value;
    }

    private static String query(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }

    /** HTTP-ошибка зависимого API с кодом без секретов запроса. */
    static final class ApiException extends RuntimeException {
        private final int status;
        ApiException(int status, String message) { super("HTTP " + status + ": " + message); this.status = status; }
        int status() { return status; }
    }
}
