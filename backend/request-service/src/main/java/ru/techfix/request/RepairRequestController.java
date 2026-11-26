package ru.techfix.request;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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

@RestController
@RequestMapping("/api/v1/requests")
public class RepairRequestController {
    private final RepairRequestRepository requests;
    private final ReferenceClient references;
    private final AccessControl access;
    private final ScheduleClient schedule;
    private final RequestOutboxRepository outbox;

    RepairRequestController(RepairRequestRepository requests, ReferenceClient references,
            AccessControl access, ScheduleClient schedule, RequestOutboxRepository outbox) {
        this.requests = requests; this.references = references; this.access = access;
        this.schedule = schedule; this.outbox = outbox;
    }

    @PostMapping
    @Transactional
    public ResponseEntity<RequestView> create(@Valid @RequestBody NewRequest input) {
        access.requireOwnerOrStaff(input.customerId());
        references.requireCustomer(input.customerId());
        ReferenceClient.DeviceRef device = references.requireDevice(input.customerId(), input.deviceId());
        ReferenceClient.ServiceRef service = references.requireService(input.serviceId());
        ReferenceClient.BranchRef branch = references.requireBranch(input.branchId());
        String id = UUID.randomUUID().toString();
        schedule.reserve(id, branch.id(), input.visitAt());
        RepairRequestEntity saved;
        try { saved = requests.saveAndFlush(new RepairRequestEntity(id,
                input.customerId(), device.id(), device.model(), service.id(), service.name(),
                branch.id(), branch.name(), input.visitAt(), input.note()));
            outbox.saveAndFlush(new RequestOutbox(id, input.customerId(), OutboxKind.NOTIFY,
                    "CONFIRMED", "Запись на ремонт подтверждена")); }
        catch (RuntimeException error) {
            try { schedule.release(id); }
            catch (RuntimeException releaseError) { error.addSuppressed(releaseError); }
            throw error;
        }
        return ResponseEntity.created(URI.create("/api/v1/requests/" + saved.id)).body(view(saved));
    }

    @GetMapping
    public List<RequestView> list(@RequestParam String customerId) {
        access.requireOwnerOrStaff(customerId);
        references.requireCustomer(customerId);
        return requests.findByCustomerIdOrderByCreatedAtDesc(customerId).stream()
                .map(RepairRequestController::view).toList();
    }

    @GetMapping("/active")
    public ResponseEntity<RequestView> active(@RequestParam String customerId) {
        access.requireOwnerOrStaff(customerId);
        references.requireCustomer(customerId);
        return requests.findFirstByCustomerIdAndStatusOrderByCreatedAtDesc(customerId, RequestStatus.IN_PROGRESS)
                .map(RepairRequestController::view).map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @GetMapping("/{id}")
    public RequestView get(@PathVariable String id) {
        RepairRequestEntity value = find(id);
        access.requireOwnerOrStaff(value.customerId);
        return view(value);
    }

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

    private RepairRequestEntity find(String id) {
        return requests.findById(id)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Request not found"));
    }

    private static RequestView view(RepairRequestEntity value) {
        return new RequestView(value.id, value.customerId, value.deviceId, value.deviceModel,
                value.serviceId, value.serviceName, value.branchId, value.branchName,
                value.visitAt, value.note, value.status, value.createdAt, value.closedAt);
    }

    public record NewRequest(@NotBlank String customerId, @NotBlank String deviceId,
            @NotBlank String serviceId, @NotBlank String branchId,
            @NotNull @Future OffsetDateTime visitAt, @Size(max = 1000) String note) {}
    public record StatusChange(@NotNull RequestStatus status) {}
    public record RequestView(String id, String customerId, String deviceId, String deviceModel,
            String serviceId, String serviceName, String branchId, String branchName,
            OffsetDateTime visitAt, String note, RequestStatus status,
            OffsetDateTime createdAt, OffsetDateTime closedAt) {}
}

enum RequestStatus { CONFIRMED, IN_PROGRESS, DONE, CANCELLED }

@Entity @Table(name = "repair_requests")
class RepairRequestEntity {
    @Id String id;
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
    protected RepairRequestEntity() {}
    RepairRequestEntity(String id, String customerId, String deviceId, String deviceModel,
            String serviceId, String serviceName, String branchId, String branchName,
            OffsetDateTime visitAt, String note) {
        this.id = id; this.customerId = customerId; this.deviceId = deviceId; this.deviceModel = deviceModel;
        this.serviceId = serviceId; this.serviceName = serviceName;
        this.branchId = branchId; this.branchName = branchName;
        this.visitAt = visitAt; this.note = note; this.status = RequestStatus.CONFIRMED;
        this.createdAt = OffsetDateTime.now();
    }
}

interface RepairRequestRepository extends JpaRepository<RepairRequestEntity, String> {
    List<RepairRequestEntity> findByCustomerIdOrderByCreatedAtDesc(String customerId);
    java.util.Optional<RepairRequestEntity> findFirstByCustomerIdAndStatusOrderByCreatedAtDesc(
            String customerId, RequestStatus status);
}
