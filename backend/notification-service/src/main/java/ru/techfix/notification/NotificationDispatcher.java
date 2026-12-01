package ru.techfix.notification;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Доставляет сохранённые события по HTTP с семантикой «как минимум один раз».
 * Событие сначала атомарно захватывается в БД. Получатель должен использовать
 * {@code id} для дедупликации: при сбое после HTTP 2xx, но до записи результата,
 * событие может прийти повторно с тем же идентификатором.
 */
@Component
class NotificationDispatcher {
    private static final int MAX_ATTEMPTS = 8;
    private final NotificationRepository notifications;
    private final String webhookUrl;
    private final byte[] signingKey;
    private final ObjectMapper mapper;
    private final HttpClient client;

    /**
     * Проверяет конфигурацию при старте и создаёт клиент с ограниченным временем ожидания.
     * Пустой URL означает локальный режим: событие остаётся во входящих и помечается
     * доставленным без внешнего HTTP-вызова. При заданном URL нужен ключ от 32 символов.
     */
    NotificationDispatcher(NotificationRepository notifications,
            @Value("${techfix.webhook-url:}") String webhookUrl,
            @Value("${techfix.webhook-key:}") String webhookKey,
            ObjectMapper mapper) {
        this.notifications = notifications;
        this.webhookUrl = webhookUrl.trim();
        this.signingKey = webhookKey.getBytes(StandardCharsets.UTF_8);
        this.mapper = mapper;
        if (!this.webhookUrl.isBlank()) {
            URI uri = URI.create(this.webhookUrl);
            if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null)
                throw new IllegalArgumentException("Webhook URL must be an HTTP(S) URL without credentials or fragment");
            if (signingKey.length < 32)
                throw new IllegalArgumentException("NOTIFICATION_WEBHOOK_KEY must contain at least 32 UTF-8 bytes");
        }
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    }

    /** Возвращает состояние настройки без раскрытия URL или ключа. */
    boolean isConfigured() { return !webhookUrl.isBlank(); }

    /**
     * Обрабатывает не более пятидесяти готовых событий за проход. Уникальный токен
     * захвата защищает результат от записи устаревшим работником после истечения аренды.
     */
    @Scheduled(fixedDelayString = "${techfix.dispatch-delay-ms:5000}")
    void dispatch() {
        OffsetDateTime now = OffsetDateTime.now();
        for (Notification candidate : notifications.findReady(now, PageRequest.of(0, 50))) {
            String claim = UUID.randomUUID().toString();
            if (notifications.claim(candidate.internalId, claim, now, now.plusSeconds(30)) != 1)
                continue;
            Notification event = notifications.findById(candidate.internalId).orElseThrow();
            try {
                if (isConfigured()) send(event);
                notifications.delivered(event.internalId, claim, OffsetDateTime.now());
            } catch (IOException | RuntimeException error) {
                recordFailure(event, claim, error instanceof WebhookStatusException
                        ? "HTTP " + ((WebhookStatusException) error).status : error.getClass().getSimpleName());
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                recordFailure(event, claim, "InterruptedException");
                return;
            }
        }
    }

    /**
     * Отправляет точно те байты JSON, по которым рассчитана HMAC-SHA256 подпись.
     * Подпись покрывает десятичное время Unix в секундах, точку и тело запроса.
     * Секрет никогда не включается в HTTP-заголовки, тело или диагностический ответ.
     */
    private void send(Notification event) throws IOException, InterruptedException {
        byte[] body = mapper.writeValueAsBytes(new Delivery(event.eventId, event.customerId,
                event.requestId, event.type, event.message));
        String timestamp = Long.toString(Instant.now().getEpochSecond());
        HttpRequest request = HttpRequest.newBuilder(URI.create(webhookUrl))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json; charset=utf-8")
                .header("X-TechFix-Event-Id", event.eventId)
                .header("X-TechFix-Timestamp", timestamp)
                .header("X-TechFix-Signature", "sha256=" + signature(timestamp, body))
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
        int status = client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        if (status < 200 || status >= 300) throw new WebhookStatusException(status);
    }

    /** Вычисляет HMAC без промежуточного преобразования исходного JSON. */
    private String signature(String timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signingKey, "HmacSHA256"));
            mac.update(timestamp.getBytes(StandardCharsets.US_ASCII));
            mac.update((byte) '.');
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", error);
        }
    }

    /** Сохраняет код ошибки и ограниченную экспоненциальную задержку следующей попытки. */
    private void recordFailure(Notification event, String claim, String error) {
        boolean exhausted = event.attempts >= MAX_ATTEMPTS;
        long delay = Math.min(3600, 10L << Math.min(event.attempts - 1, 8));
        notifications.failed(event.internalId, claim,
                exhausted ? DeliveryStatus.FAILED : DeliveryStatus.PENDING,
                OffsetDateTime.now().plusSeconds(delay), error);
    }

    /** Стабильное тело внешнего события; {@code id} служит ключом дедупликации. */
    private record Delivery(String id, String customerId, String requestId, String type,
            String message) {}

    /** Сохраняет только HTTP-статус, чтобы тело ответа получателя не попало в БД. */
    private static final class WebhookStatusException extends RuntimeException {
        private final int status;
        /** Сохраняет статус ответа webhook для решения о повторной попытке. */
        private WebhookStatusException(int status) { this.status = status; }
    }
}
