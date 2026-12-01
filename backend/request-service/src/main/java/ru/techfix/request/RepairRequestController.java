package ru.techfix.request;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.transaction.Transactional;
import java.net.URI;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import ru.techfix.security.AccessControl;
import ru.techfix.security.TokenCodec;

/** Создаёт заявки, выдаёт их клиенту и управляет переходами статусов. */
@RestController
@RequestMapping("/api/v1/requests")
public class RepairRequestController {
    private final RepairRequestRepository requests;
    private final ReferenceClient references;
    private final AccessControl access;
    private final ScheduleClient schedule;
    private final RequestOutboxRepository outbox;

    /** Подключает хранилище, справочники, расписание и очередь событий. */
    RepairRequestController(RepairRequestRepository requests, ReferenceClient references,
            AccessControl access, ScheduleClient schedule, RequestOutboxRepository outbox) {
        this.requests = requests; this.references = references; this.access = access;
        this.schedule = schedule; this.outbox = outbox;
    }

    /**
     * Проверяет ссылки, резервирует интервал и сохраняет подтверждённую заявку.
     * При ошибке сохранения пытается освободить созданную бронь.
     * @param input устройство, услуга, филиал и время визита
     * @return HTTP 201 и созданная заявка
     */
    @PostMapping
    @Transactional
    public ResponseEntity<RequestView> create(@Valid @RequestBody NewRequest input) {
        access.requireOwnerOrStaff(input.customerId());
        references.requireCustomer(input.customerId());
        ReferenceClient.DeviceRef device = references.requireDevice(input.customerId(), input.deviceId());
        ReferenceClient.ServiceRef service = references.requireService(input.serviceId());
        ReferenceClient.BranchRef branch = references.requireBranch(input.branchId());
        String publicId = UUID.randomUUID().toString();
        schedule.reserve(publicId, branch.id(), input.visitAt());
        RepairRequestEntity saved;
        try { saved = requests.saveAndFlush(new RepairRequestEntity(publicId,
                input.customerId(), device.id(), device.model(), service.id(), service.name(),
                branch.id(), branch.name(), input.visitAt(), input.note()));
            outbox.saveAndFlush(new RequestOutbox(publicId, input.customerId(), OutboxKind.NOTIFY,
                    "CONFIRMED", "Запись на ремонт подтверждена")); }
        catch (RuntimeException error) {
            try { schedule.release(publicId); }
            catch (RuntimeException releaseError) { error.addSuppressed(releaseError); }
            throw error;
        }
        return ResponseEntity.created(URI.create("/api/v1/requests/" + saved.publicId)).body(view(saved));
    }

    /**
     * Возвращает заявки клиента от новых к старым.
     * @param customerId идентификатор владельца заявок
     * @return список принадлежащих ему заявок
     */
    @GetMapping
    public List<RequestView> list(@RequestParam String customerId) {
        access.requireOwnerOrStaff(customerId);
        references.requireCustomer(customerId);
        return requests.findByCustomerIdOrderByCreatedAtDesc(customerId).stream()
                .map(RepairRequestController::view).toList();
    }

    /**
     * Возвращает все заявки сотруднику от новых к старым.
     * Маршрут отделён от списка конкретного клиента, чтобы не ослаблять его
     * проверку владельца и не делать параметр {@code customerId} неоднозначным.
     * @return полный список заявок для административной консоли
     */
    @GetMapping("/all")
    public List<RequestView> all() {
        access.require(TokenCodec.Role.STAFF);
        return requests.findAllByOrderByCreatedAtDesc().stream()
                .map(RepairRequestController::view).toList();
    }

    /**
     * Возвращает последнюю заявку в работе или HTTP 204.
     * @param customerId идентификатор владельца заявок
     * @return активная заявка либо пустой ответ
     */
    @GetMapping("/active")
    public ResponseEntity<RequestView> active(@RequestParam String customerId) {
        access.requireOwnerOrStaff(customerId);
        references.requireCustomer(customerId);
        return requests.findFirstByCustomerIdAndStatusOrderByCreatedAtDesc(customerId, RequestStatus.IN_PROGRESS)
                .map(RepairRequestController::view).map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    /**
     * Возвращает заявку после проверки доступа к данным её владельца.
     * @param id идентификатор заявки
     * @return данные найденной заявки
     */
    @GetMapping("/{id}")
    public RequestView get(@PathVariable String id) {
        TokenCodec.Principal principal = access.principal();
        RepairRequestEntity value = find(id);
        requireVisible(principal, value.customerId);
        return view(value);
    }

    /**
     * Применяет допустимый переход статуса и записывает события в outbox.
     * Отмена заявки также ставит освобождение брони в очередь.
     * @param id идентификатор заявки
     * @param input целевой статус
     * @return обновлённая заявка
     */
    @PatchMapping("/{id}/status")
    @Transactional
    public RequestView changeStatus(@PathVariable String id, @Valid @RequestBody StatusChange input) {
        access.require(TokenCodec.Role.STAFF);
        RepairRequestEntity value = find(id);
        boolean valid = switch (value.status) {
            case CONFIRMED -> input.status() == RequestStatus.IN_PROGRESS || input.status() == RequestStatus.CANCELLED;
            case IN_PROGRESS -> input.status() == RequestStatus.DONE;
            case DONE, CANCELLED -> false;
        };
        if (!valid) throw new ResponseStatusException(CONFLICT, "Invalid status transition");
        value.status = input.status();
        if (value.status == RequestStatus.DONE || value.status == RequestStatus.CANCELLED)
            value.closedAt = OffsetDateTime.now();
        RequestView updated;
        try { updated = view(requests.saveAndFlush(value)); }
        catch (ObjectOptimisticLockingFailureException error) {
            throw new ResponseStatusException(CONFLICT, "Request changed concurrently", error);
        }
        outbox.save(new RequestOutbox(id, value.customerId, OutboxKind.NOTIFY,
                value.status.name(), "Статус заявки: " + value.status.name()));
        if (value.status == RequestStatus.CANCELLED)
            outbox.save(new RequestOutbox(id, value.customerId, OutboxKind.RELEASE_SLOT,
                    "CANCELLED", "Release reservation"));
        return updated;
    }

    /** Находит заявку или возвращает HTTP 404. */
    private RepairRequestEntity find(String id) {
        return requests.findByPublicId(id)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Request not found"));
    }

    /** Скрывает само существование чужой заявки от клиента по её публичному ID. */
    private static void requireVisible(TokenCodec.Principal principal, String customerId) {
        if (principal.role() == TokenCodec.Role.CUSTOMER && !principal.subject().equals(customerId))
            throw new ResponseStatusException(NOT_FOUND, "Request not found");
    }

    /** Формирует снимок заявки для API. */
    private static RequestView view(RepairRequestEntity value) {
        return new RequestView(value.publicId, value.customerId, value.deviceId, value.deviceModel,
                value.serviceId, value.serviceName, value.branchId, value.branchName,
                value.visitAt, value.note, value.status, value.createdAt, value.closedAt);
    }

    /**
     * Проверяемые данные записи на ремонт.
     * @param customerId клиент, который делает запись
     * @param deviceId принадлежащее ему устройство
     * @param serviceId выбранная услуга
     * @param branchId выбранный филиал
     * @param visitAt будущее время визита с часовым поясом
     * @param note необязательный комментарий длиной до 1000 символов
     */
    public record NewRequest(@NotBlank String customerId, @NotBlank String deviceId,
            @NotBlank String serviceId, @NotBlank String branchId,
            @NotNull @Future OffsetDateTime visitAt, @Size(max = 1000) String note) {}
    /**
     * Новый статус заявки, заданный сотрудником.
     * @param status целевое состояние
     */
    public record StatusChange(@NotNull RequestStatus status) {}
    /**
     * Данные заявки, включая названия справочников на момент записи.
     * @param id публичный идентификатор заявки; внутренний ключ БД не сериализуется
     * @param customerId владелец заявки
     * @param deviceId идентификатор устройства
     * @param deviceModel модель устройства на момент записи
     * @param serviceId идентификатор услуги
     * @param serviceName название услуги на момент записи
     * @param branchId идентификатор филиала
     * @param branchName название филиала на момент записи
     * @param visitAt время назначенного визита
     * @param note комментарий клиента
     * @param status текущее состояние заявки
     * @param createdAt время создания заявки
     * @param closedAt время завершения или отмены; {@code null} для открытой заявки
     */
    public record RequestView(String id, String customerId, String deviceId, String deviceModel,
            String serviceId, String serviceName, String branchId, String branchName,
            OffsetDateTime visitAt, String note, RequestStatus status,
            OffsetDateTime createdAt, OffsetDateTime closedAt) {}
}

/** Допустимые состояния заявки. */
enum RequestStatus { CONFIRMED, IN_PROGRESS, DONE, CANCELLED }

/** Заявка с отдельным внутренним ключом БД и публичным UUID для API. */
@Entity @Table(name = "repair_requests")
class RepairRequestEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long internalId;
    @Column(name = "public_id", nullable = false, unique = true) String publicId;
    String customerId;
    String deviceId;
    String deviceModel;
    String serviceId;
    String serviceName;
    String branchId;
    String branchName;
    OffsetDateTime visitAt;
    @Column(length = 1000) String note;
    @Enumerated(EnumType.STRING) RequestStatus status;
    OffsetDateTime createdAt;
    OffsetDateTime closedAt;
    @Version long version;
    /** Создаёт запись заявки; пустой конструктор используется JPA. */
    protected RepairRequestEntity() {}
    /** Создаёт заявку с публичным ID, владельцем и деталями записи на ремонт. */
    RepairRequestEntity(String publicId, String customerId, String deviceId, String deviceModel,
            String serviceId, String serviceName, String branchId, String branchName,
            OffsetDateTime visitAt, String note) {
        this.publicId = publicId; this.customerId = customerId; this.deviceId = deviceId; this.deviceModel = deviceModel;
        this.serviceId = serviceId; this.serviceName = serviceName;
        this.branchId = branchId; this.branchName = branchName;
        this.visitAt = visitAt; this.note = note; this.status = RequestStatus.CONFIRMED;
        this.createdAt = OffsetDateTime.now();
    }
}

/** Запросы списка и активной заявки по владельцу. */
interface RepairRequestRepository extends JpaRepository<RepairRequestEntity, Long> {
    /** Находит заявку по публичному идентификатору из клиентского API. */
    java.util.Optional<RepairRequestEntity> findByPublicId(String publicId);
    /** Возвращает новые заявки перед более ранними. */
    List<RepairRequestEntity> findAllByOrderByCreatedAtDesc();
    /** Возвращает заявки клиента в обратном порядке создания. */
    List<RepairRequestEntity> findByCustomerIdOrderByCreatedAtDesc(String customerId);
    /** Находит последнюю заявку клиента с заданным статусом. */
    java.util.Optional<RepairRequestEntity> findFirstByCustomerIdAndStatusOrderByCreatedAtDesc(
            String customerId, RequestStatus status);
}
