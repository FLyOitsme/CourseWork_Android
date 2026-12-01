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
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.annotation.Transactional;
import ru.techfix.security.AccessControl;
import ru.techfix.security.TokenCodec;

/** Принимает события заявок и выдаёт уведомления их владельцу. */
@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {
    private final NotificationRepository notifications;
    private final AccessControl access;
    private final NotificationDispatcher dispatcher;

    /** Подключает хранилище уведомлений и проверку доступа. */
    NotificationController(NotificationRepository notifications, AccessControl access,
            NotificationDispatcher dispatcher) {
        this.notifications = notifications; this.access = access; this.dispatcher = dispatcher;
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
            if (!sameEvent(existing, input))
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Event id reused");
            return view(existing);
        }
        try {
            return view(notifications.saveAndFlush(new Notification(input.id(), input.customerId(),
                    input.requestId(), input.type(), input.message())));
        } catch (DataIntegrityViolationException error) {
            Notification raced = notifications.findByEventId(input.id()).orElseThrow(() -> error);
            if (!sameEvent(raced, input)) throw new ResponseStatusException(HttpStatus.CONFLICT, "Event id reused");
            return view(raced);
        }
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

    /**
     * Показывает сотруднику последние сто событий и диагностические поля доставки.
     * Внутренний первичный ключ базы данных и секрет подписи не входят в ответ.
     * @return журнал доставки от новых событий к старым
     */
    @GetMapping("/delivery")
    public List<DeliveryView> delivery() {
        access.require(TokenCodec.Role.STAFF);
        return notifications.findAllByOrderByCreatedAtDesc(PageRequest.of(0, 100)).stream()
                .map(n -> new DeliveryView(n.eventId, n.customerId, n.requestId,
                        n.type, n.message, n.status, n.attempts, n.nextAttemptAt,
                        n.deliveredAt, n.lastError)).toList();
    }

    /**
     * Сообщает сотруднику, включена ли внешняя доставка, без раскрытия URL и ключа.
     * @return режим доставки
     */
    @GetMapping("/webhook")
    public WebhookStatus webhook() {
        access.require(TokenCodec.Role.STAFF);
        return new WebhookStatus(dispatcher.isConfigured());
    }

    /**
     * Создаёт отдельное тестовое событие с новым публичным ID для проверки webhook.
     * @return событие, которое появится в журнале доставки
     */
    @PostMapping("/webhook/test")
    public NotificationView testWebhook() {
        access.require(TokenCodec.Role.STAFF);
        if (!dispatcher.isConfigured()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Webhook is not configured");
        return view(notifications.save(new Notification(UUID.randomUUID().toString(), "staff",
                "webhook-test", "WEBHOOK_TEST", "Проверка доставки webhook")));
    }

    /**
     * Возвращает зависшее или исчерпавшее попытки событие в очередь.
     * Успешно доставленное событие нельзя отправить повторно вручную.
     * @param eventId публичный ID события из журнала
     * @return обновлённое состояние доставки
     */
    @PostMapping("/{eventId}/retry")
    public NotificationView retry(@PathVariable String eventId) {
        access.require(TokenCodec.Role.STAFF);
        Notification n = notifications.findByEventId(eventId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (n.status != DeliveryStatus.FAILED && n.status != DeliveryStatus.PENDING)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Event is already delivered or sending");
        if (notifications.retry(n.internalId, OffsetDateTime.now()) != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Event changed concurrently");
        return view(notifications.findByEventId(eventId).orElseThrow());
    }

    /** Сравнивает все неизменяемые поля, чтобы повторный ID не менял содержимое события. */
    private static boolean sameEvent(Notification n, NewNotification input) {
        return n.customerId.equals(input.customerId()) && n.requestId.equals(input.requestId())
                && n.type.equals(input.type()) && n.message.equals(input.message());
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
    public record NewNotification(@NotBlank @Size(max = 64)
            @Pattern(regexp = "[A-Za-z0-9._:-]+") String id,
            @NotBlank @Size(max = 64) String customerId,
            @NotBlank @Size(max = 64) String requestId,
            @NotBlank @Size(max = 255) String type,
            @NotBlank @Size(max = 255) String message) {}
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

    /**
     * Диагностика доставки для сотрудника; содержит только публичные идентификаторы.
     * @param id публичный ID события, пригодный для дедупликации и ручного повтора
     * @param customerId адресат события
     * @param requestId публичный ID связанной заявки или {@code webhook-test}
     * @param type тип изменения или {@code WEBHOOK_TEST}
     * @param message текст события без технических секретов
     * @param status текущее состояние внешней доставки
     * @param attempts число попыток в текущем цикле доставки
     * @param nextAttemptAt момент плановой следующей попытки
     * @param deliveredAt момент подтверждённого ответа 2xx либо {@code null}
     * @param lastError HTTP-статус или имя ошибки без тела ответа получателя
     */
    public record DeliveryView(String id, String customerId, String requestId, String type,
            String message, DeliveryStatus status, int attempts, OffsetDateTime nextAttemptAt,
            OffsetDateTime deliveredAt, String lastError) {}

    /**
     * Безопасный ответ о состоянии конфигурации webhook.
     * @param configured {@code true}, если URL и ключ прошли проверку при запуске
     */
    public record WebhookStatus(boolean configured) {}
}

/** Состояние внешней доставки уведомления. */
enum DeliveryStatus { PENDING, SENDING, DELIVERED, FAILED }

/** Уведомление с внутренним ключом БД и отдельным публичным ID события. */
@Entity @Table(name = "notifications")
class Notification {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long internalId;
    @jakarta.persistence.Column(name = "event_id", nullable = false, unique = true, length = 64) String eventId;
    @jakarta.persistence.Column(length = 64) String customerId;
    @jakarta.persistence.Column(length = 64) String requestId;
    String type;
    String message;
    @Enumerated(EnumType.STRING) DeliveryStatus status;
    int attempts;
    OffsetDateTime createdAt;
    OffsetDateTime nextAttemptAt;
    OffsetDateTime leaseUntil;
    OffsetDateTime deliveredAt;
    String lastError;
    @jakarta.persistence.Column(length = 64) String claimToken;
    /** Создаёт запись уведомления; пустой конструктор используется JPA. */
    protected Notification() {}
    /** Создаёт уведомление о событии заявки для асинхронной отправки. */
    Notification(String eventId, String customerId, String requestId, String type, String message) {
        this.eventId = eventId; this.customerId = customerId; this.requestId = requestId;
        this.type = type; this.message = message; this.status = DeliveryStatus.PENDING;
        this.createdAt = OffsetDateTime.now(); this.nextAttemptAt = createdAt;
    }
}

/** Запросы уведомлений клиента и очереди повторной доставки. */
interface NotificationRepository extends JpaRepository<Notification, Long> {
    /** Находит уведомление по внешнему идентификатору события для дедупликации. */
    java.util.Optional<Notification> findByEventId(String eventId);
    /** Возвращает новые уведомления клиента перед более ранними. */
    List<Notification> findByCustomerIdOrderByCreatedAtDesc(String customerId);
    /** Возвращает историю всех уведомлений в обратном порядке времени. */
    List<Notification> findAllByOrderByCreatedAtDesc(Pageable pageable);

    /** Находит готовые события, включая захваты, срок которых истёк после сбоя процесса. */
    @Query("select n from Notification n where (n.status = 'PENDING' and n.nextAttemptAt <= :now) "
            + "or (n.status = 'SENDING' and n.leaseUntil <= :now) order by n.createdAt")
    List<Notification> findReady(OffsetDateTime now, Pageable page);

    /** Захватывает событие атомарно: только один обработчик получит значение 1. */
    @Modifying @Transactional
    @Query("update Notification n set n.status = 'SENDING', n.claimToken = :token, "
            + "n.leaseUntil = :until, n.attempts = n.attempts + 1 "
            + "where n.internalId = :id and ((n.status = 'PENDING' and n.nextAttemptAt <= :now) "
            + "or (n.status = 'SENDING' and n.leaseUntil <= :now))")
    int claim(Long id, String token, OffsetDateTime now, OffsetDateTime until);

    /** Завершает только тот захват, которому принадлежит переданный токен. */
    @Modifying @Transactional
    @Query("update Notification n set n.status = 'DELIVERED', n.deliveredAt = :now, "
            + "n.leaseUntil = null, n.claimToken = null, n.lastError = null "
            + "where n.internalId = :id and n.status = 'SENDING' and n.claimToken = :token")
    int delivered(Long id, String token, OffsetDateTime now);

    /** Сохраняет ошибку и время следующей попытки, не затрагивая чужой захват. */
    @Modifying @Transactional
    @Query("update Notification n set n.status = :status, n.nextAttemptAt = :next, "
            + "n.lastError = :error, n.leaseUntil = null, n.claimToken = null "
            + "where n.internalId = :id and n.status = 'SENDING' and n.claimToken = :token")
    int failed(Long id, String token, DeliveryStatus status, OffsetDateTime next, String error);

    /** Повтор вручную выполняется одной SQL-командой и не перезаписывает новый захват. */
    @Modifying @Transactional
    @Query("update Notification n set n.status = 'PENDING', n.attempts = 0, "
            + "n.nextAttemptAt = :now, n.lastError = null, n.leaseUntil = null, n.claimToken = null "
            + "where n.internalId = :id and n.status in ('FAILED', 'PENDING')")
    int retry(Long id, OffsetDateTime now);
}
