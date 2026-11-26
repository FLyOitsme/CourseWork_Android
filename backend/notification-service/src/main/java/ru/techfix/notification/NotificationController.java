package ru.techfix.notification;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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

@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {
    private final NotificationRepository notifications;
    private final AccessControl access;

    NotificationController(NotificationRepository notifications, AccessControl access) {
        this.notifications = notifications; this.access = access;
    }

    @PostMapping
    public NotificationView enqueue(@Valid @RequestBody NewNotification input) {
        access.require(TokenCodec.Role.SERVICE);
        Notification existing = notifications.findById(input.id()).orElse(null);
        if (existing != null) {
            if (!existing.customerId.equals(input.customerId()) || !existing.requestId.equals(input.requestId()))
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Event id reused");
            return view(existing);
        }
        return view(notifications.save(new Notification(input.id(), input.customerId(),
                input.requestId(), input.type(), input.message())));
    }

    @GetMapping
    public List<NotificationView> list(@RequestParam String customerId) {
        access.requireOwnerOrStaff(customerId);
        return notifications.findByCustomerIdOrderByCreatedAtDesc(customerId).stream()
                .map(NotificationController::view).toList();
    }

    private static NotificationView view(Notification n) {
        return new NotificationView(n.id, n.requestId, n.type, n.message, n.status,
                n.attempts, n.createdAt);
    }

    public record NewNotification(@NotBlank String id, @NotBlank String customerId,
            @NotBlank String requestId, @NotBlank String type, @NotBlank String message) {}
    public record NotificationView(String id, String requestId, String type, String message,
            DeliveryStatus status, int attempts, OffsetDateTime createdAt) {}
}

enum DeliveryStatus { PENDING, DELIVERED }

@Entity @Table(name = "notifications")
class Notification {
    @Id String id;
    String customerId;
    String requestId;
    String type;
    String message;
    @Enumerated(EnumType.STRING) DeliveryStatus status;
    int attempts;
    OffsetDateTime createdAt;
    OffsetDateTime nextAttemptAt;
    protected Notification() {}
    Notification(String id, String customerId, String requestId, String type, String message) {
        this.id = id; this.customerId = customerId; this.requestId = requestId;
        this.type = type; this.message = message; this.status = DeliveryStatus.PENDING;
        this.createdAt = OffsetDateTime.now(); this.nextAttemptAt = createdAt;
    }
}

interface NotificationRepository extends JpaRepository<Notification, String> {
    List<Notification> findByCustomerIdOrderByCreatedAtDesc(String customerId);
    List<Notification> findByStatusAndNextAttemptAtBefore(DeliveryStatus status, OffsetDateTime before);
}

@Component
class NotificationDispatcher {
    private final NotificationRepository notifications;
    private final String webhookUrl;
    private final String webhookKey;
    private final RestClient client;

    NotificationDispatcher(NotificationRepository notifications,
            @Value("${techfix.webhook-url:}") String webhookUrl,
            @Value("${techfix.webhook-key:}") String webhookKey) {
        this.notifications = notifications; this.webhookUrl = webhookUrl; this.webhookKey = webhookKey;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000); factory.setReadTimeout(3000);
        this.client = RestClient.builder().requestFactory(factory).build();
    }

    @Scheduled(fixedDelayString = "${techfix.dispatch-delay-ms:5000}")
    void dispatch() {
        for (Notification n : notifications.findByStatusAndNextAttemptAtBefore(
                DeliveryStatus.PENDING, OffsetDateTime.now().plusNanos(1))) {
            try {
                if (!webhookUrl.isBlank()) client.post().uri(webhookUrl)
                        .header("X-Webhook-Key", webhookKey)
                        .body(new Delivery(n.id, n.customerId, n.requestId, n.type, n.message))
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

    private record Delivery(String id, String customerId, String requestId, String type, String message) {}
}
