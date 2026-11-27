package ru.techfix.notification;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import ru.techfix.security.AccessControl;
import ru.techfix.security.TokenCodec;

/** Принимает события заявок и выдаёт уведомления их владельцу. */
@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {
    private final NotificationRepository notifications;
    private final AccessControl access;

    /** Подключает хранилище уведомлений и проверку доступа. */
    NotificationController(NotificationRepository notifications, AccessControl access) {
        this.notifications = notifications; this.access = access;
    }

    /**
     * Сохраняет событие от внутреннего сервиса с защитой от повторной отправки.
     * @param input идентификатор события, адресат и текст
     * @return сохранённое уведомление
     */
    @PostMapping
    public NotificationView enqueue(@Valid @RequestBody NewNotification input) {
        access.require(TokenCodec.Role.SERVICE);
        Notification existing = notifications.findByEventId(input.id()).orElse(null);
        if (existing != null) {
            if (!existing.customerId.equals(input.customerId()) || !existing.requestId.equals(input.requestId()))
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Event id reused");
            return view(existing);
        }
        return view(notifications.save(new Notification(input.id(), input.customerId(),
                input.requestId(), input.type(), input.message())));
    }

    /**
     * Возвращает уведомления клиента от новых к старым.
     * @param customerId идентификатор владельца уведомлений
     * @return сохранённые уведомления клиента
     */
    @GetMapping
    public List<NotificationView> list(@RequestParam String customerId) {
        access.requireOwnerOrStaff(customerId);
        return notifications.findByCustomerIdOrderByCreatedAtDesc(customerId).stream()
                .map(NotificationController::view).toList();
    }

    /** Создаёт ответ API из сохранённого уведомления. */
    private static NotificationView view(Notification n) {
        return new NotificationView(n.eventId, n.requestId, n.type, n.message, n.status,
                n.attempts, n.createdAt);
    }

    /**
     * Проверяемое событие для добавления в очередь доставки.
     * @param id уникальный идентификатор события для идемпотентности
     * @param customerId идентификатор адресата
     * @param requestId идентификатор заявки
     * @param type тип события, например {@code CONFIRMED}
     * @param message текст уведомления
     */
    public record NewNotification(@NotBlank String id, @NotBlank String customerId,
            @NotBlank String requestId, @NotBlank String type, @NotBlank String message) {}
    /**
     * Уведомление со статусом и числом неудачных попыток доставки.
     * @param id публичный идентификатор события; внутренний ключ БД не отдаётся
     * @param requestId связанная заявка
     * @param type тип изменения заявки
     * @param message текст для клиента
     * @param status состояние внешней доставки
     * @param attempts число неудачных попыток
     * @param createdAt время получения события
     */
    public record NotificationView(String id, String requestId, String type, String message,
            DeliveryStatus status, int attempts, OffsetDateTime createdAt) {}
}

/** Состояние внешней доставки уведомления. */
enum DeliveryStatus { PENDING, DELIVERED }

/** Уведомление с внутренним ключом БД и отдельным публичным ID события. */
@Entity @Table(name = "notifications")
class Notification {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long internalId;
    @jakarta.persistence.Column(name = "event_id", nullable = false, unique = true) String eventId;
    String customerId;
    String requestId;
    String type;
    String message;
    @Enumerated(EnumType.STRING) DeliveryStatus status;
    int attempts;
    OffsetDateTime createdAt;
    OffsetDateTime nextAttemptAt;
    protected Notification() {}
    Notification(String eventId, String customerId, String requestId, String type, String message) {
        this.eventId = eventId; this.customerId = customerId; this.requestId = requestId;
        this.type = type; this.message = message; this.status = DeliveryStatus.PENDING;
        this.createdAt = OffsetDateTime.now(); this.nextAttemptAt = createdAt;
    }
}

/** Запросы уведомлений клиента и очереди повторной доставки. */
interface NotificationRepository extends JpaRepository<Notification, Long> {
    java.util.Optional<Notification> findByEventId(String eventId);
    List<Notification> findByCustomerIdOrderByCreatedAtDesc(String customerId);
    List<Notification> findByStatusAndNextAttemptAtBefore(DeliveryStatus status, OffsetDateTime before);
}

/** Отправляет ожидающие уведомления на настроенный webhook. */
@Component
class NotificationDispatcher {
    private final NotificationRepository notifications;
    private final String webhookUrl;
    private final String webhookKey;
    private final RestClient client;

    /** Настраивает адрес и ключ webhook; пустой адрес включает локальный режим. */
    NotificationDispatcher(NotificationRepository notifications,
            @Value("${techfix.webhook-url:}") String webhookUrl,
            @Value("${techfix.webhook-key:}") String webhookKey) {
        this.notifications = notifications; this.webhookUrl = webhookUrl; this.webhookKey = webhookKey;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000); factory.setReadTimeout(3000);
        this.client = RestClient.builder().requestFactory(factory).build();
    }

    /** Доставляет готовые уведомления или назначает повтор с растущей задержкой. */
    @Scheduled(fixedDelayString = "${techfix.dispatch-delay-ms:5000}")
    void dispatch() {
        for (Notification n : notifications.findByStatusAndNextAttemptAtBefore(
                DeliveryStatus.PENDING, OffsetDateTime.now().plusNanos(1))) {
            try {
                if (!webhookUrl.isBlank()) client.post().uri(webhookUrl)
                        .header("X-Webhook-Key", webhookKey)
                        .body(new Delivery(n.eventId, n.customerId, n.requestId, n.type, n.message))
                        .retrieve().toBodilessEntity();
                n.status = DeliveryStatus.DELIVERED;
            } catch (RestClientException error) {
                n.attempts++;
                n.nextAttemptAt = OffsetDateTime.now().plusSeconds(
                        Math.min(3600, 5L << Math.min(n.attempts, 9)));
            }
            notifications.save(n);
        }
    }

    /** Тело HTTP-запроса внешней доставки. */
    private record Delivery(String id, String customerId, String requestId, String type, String message) {}
}
