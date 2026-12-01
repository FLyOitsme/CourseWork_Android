package ru.techfix.request;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import ru.techfix.security.TokenCodec;

/** Событие, которое должно быть доставлено после сохранения заявки. */
@Entity @Table(name = "request_outbox")
class RequestOutbox {
    @Id String id;
    String requestId;
    String customerId;
    @Enumerated(EnumType.STRING) OutboxKind kind;
    String type;
    String message;
    int attempts;
    OffsetDateTime nextAttemptAt;
    /** Создаёт событие исходящей очереди; пустой конструктор нужен JPA. */
    protected RequestOutbox() {}
    /** Создаёт событие заявки для последующей доставки зависимому сервису. */
    RequestOutbox(String requestId, String customerId, OutboxKind kind, String type, String message) {
        this.id = UUID.randomUUID().toString(); this.requestId = requestId;
        this.customerId = customerId; this.kind = kind; this.type = type; this.message = message;
        this.nextAttemptAt = OffsetDateTime.now();
    }
}

/** Тип фоновой операции над заявкой. */
enum OutboxKind { NOTIFY, RELEASE_SLOT }

/** Выбирает события, время повторной попытки которых наступило. */
interface RequestOutboxRepository extends JpaRepository<RequestOutbox, String> {
    /** Находит события, для которых наступило время повторной отправки. */
    List<RequestOutbox> findByNextAttemptAtBefore(OffsetDateTime before);
}

/** Доставляет уведомления и освобождает бронь с повторными попытками. */
@Component
class RequestOutboxDispatcher {
    private final RequestOutboxRepository outbox;
    private final ScheduleClient schedule;
    private final RestClient notifications;
    private final TokenCodec tokens;

    /** Настраивает очередь, расписание и HTTP-клиент уведомлений. */
    RequestOutboxDispatcher(RequestOutboxRepository outbox, ScheduleClient schedule,
            @Value("${techfix.notification-url}") String notificationUrl,
            @Value("${techfix.token-secret}") String secret) {
        this.outbox = outbox; this.schedule = schedule; this.tokens = new TokenCodec(secret);
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000); factory.setReadTimeout(3000);
        notifications = RestClient.builder().baseUrl(notificationUrl).requestFactory(factory).build();
    }

    /** Обрабатывает готовые события и переносит неудачные на следующую попытку. */
    @Scheduled(fixedDelayString = "${techfix.outbox-delay-ms:5000}")
    void dispatch() {
        for (RequestOutbox event : outbox.findByNextAttemptAtBefore(OffsetDateTime.now().plusNanos(1))) {
            try {
                if (event.kind == OutboxKind.RELEASE_SLOT) schedule.release(event.requestId);
                else notifications.post().uri("/api/v1/notifications")
                        .headers(headers -> headers.setBearerAuth(
                                tokens.issue("request-service", TokenCodec.Role.SERVICE, 60)))
                        .body(new NotificationEvent(event.id, event.customerId, event.requestId,
                                event.type, event.message)).retrieve().toBodilessEntity();
                outbox.delete(event);
            } catch (RestClientException | org.springframework.web.server.ResponseStatusException error) {
                event.attempts++;
                event.nextAttemptAt = OffsetDateTime.now().plusSeconds(
                        Math.min(3600, 5L << Math.min(event.attempts, 9)));
                outbox.save(event);
            }
        }
    }

    /** Тело события для сервиса уведомлений. */
    private record NotificationEvent(String id, String customerId, String requestId,
            String type, String message) {}
}
