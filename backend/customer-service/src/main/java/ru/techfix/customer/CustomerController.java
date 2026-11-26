package ru.techfix.customer;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.CONFLICT;
import ru.techfix.security.AccessControl;
import ru.techfix.security.TokenCodec;

@RestController
@RequestMapping("/api/v1/customers")
public class CustomerController {
    private final CustomerRepository customers;
    private final DeviceRepository devices;
    private final AccessControl access;

    CustomerController(CustomerRepository customers, DeviceRepository devices, AccessControl access) {
        this.customers = customers;
        this.devices = devices;
        this.access = access;
    }

    @GetMapping("/{customerId}")
    public CustomerView customer(@PathVariable String customerId) {
        access.requireOwnerOrStaff(customerId);
        return view(findCustomer(customerId));
    }

    @PostMapping
    public ResponseEntity<CustomerView> createCustomer(@Valid @RequestBody NewCustomer input) {
        String id = access.require(TokenCodec.Role.CUSTOMER).subject();
        if (customers.existsById(id)) throw new ResponseStatusException(CONFLICT, "Profile exists");
        CustomerEntity saved;
        try { saved = customers.saveAndFlush(new CustomerEntity(id,
                input.name(), input.phone(), input.clientSince(), 0)); }
        catch (DataIntegrityViolationException error) {
            throw new ResponseStatusException(CONFLICT, "Profile exists", error);
        }
        return ResponseEntity.created(URI.create("/api/v1/customers/" + saved.id)).body(view(saved));
    }

    @GetMapping("/{customerId}/devices")
    public List<DeviceView> devices(@PathVariable String customerId) {
        access.requireOwnerOrStaff(customerId);
        findCustomer(customerId);
        return devices.findByCustomerIdOrderByModelAsc(customerId).stream().map(CustomerController::view).toList();
    }

    @GetMapping("/{customerId}/devices/{deviceId}")
    public DeviceView device(@PathVariable String customerId, @PathVariable String deviceId) {
        access.requireOwnerOrStaff(customerId);
        findCustomer(customerId);
        return view(devices.findByIdAndCustomerId(deviceId, customerId)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Device not found")));
    }

    @PostMapping("/{customerId}/devices")
    public ResponseEntity<DeviceView> createDevice(@PathVariable String customerId,
            @Valid @RequestBody NewDevice input) {
        access.requireOwnerOrStaff(customerId);
        findCustomer(customerId);
        DeviceEntity saved = devices.save(new DeviceEntity(UUID.randomUUID().toString(), customerId,
                input.model(), input.serial(), input.primary()));
        return ResponseEntity.created(URI.create("/api/v1/customers/" + customerId + "/devices/" + saved.id))
                .body(view(saved));
    }

    private CustomerEntity findCustomer(String id) {
        return customers.findById(id)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Customer not found"));
    }

    private static CustomerView view(CustomerEntity value) {
        return new CustomerView(value.id, value.name, value.phone, value.clientSince, value.balance);
    }

    private static DeviceView view(DeviceEntity value) {
        return new DeviceView(value.id, value.customerId, value.model, value.serial, value.primaryDevice);
    }

    public record CustomerView(String id, String name, String phone, int clientSince, int balance) {}
    public record DeviceView(String id, String customerId, String model, String serial, boolean primary) {}
    public record NewCustomer(@NotBlank String name, @NotBlank String phone, @Min(2000) int clientSince) {}
    public record NewDevice(@NotBlank String model, @NotBlank String serial, boolean primary) {}
}

@Entity @Table(name = "customers")
class CustomerEntity {
    @Id String id;
    String name;
    String phone;
    int clientSince;
    int balance;
    protected CustomerEntity() {}
    CustomerEntity(String id, String name, String phone, int clientSince, int balance) {
        this.id = id; this.name = name; this.phone = phone;
        this.clientSince = clientSince; this.balance = balance;
    }
}

@Entity @Table(name = "devices")
class DeviceEntity {
    @Id String id;
    String customerId;
    String model;
    String serial;
    boolean primaryDevice;
    protected DeviceEntity() {}
    DeviceEntity(String id, String customerId, String model, String serial, boolean primaryDevice) {
        this.id = id; this.customerId = customerId; this.model = model;
        this.serial = serial; this.primaryDevice = primaryDevice;
    }
}

interface CustomerRepository extends JpaRepository<CustomerEntity, String> {}
interface DeviceRepository extends JpaRepository<DeviceEntity, String> {
    List<DeviceEntity> findByCustomerIdOrderByModelAsc(String customerId);
    java.util.Optional<DeviceEntity> findByIdAndCustomerId(String id, String customerId);
}

@org.springframework.context.annotation.Configuration
class CustomerSeed {
    @Bean CommandLineRunner seedCustomers(CustomerRepository customers, DeviceRepository devices) {
        return args -> {
            if (!customers.existsById("demo")) {
                customers.save(new CustomerEntity("demo", "Сергей Иванов", "+7 (999) 000-00-00", 2025, 640));
            }
            if (!devices.existsById("mac")) devices.save(new DeviceEntity("mac", "demo", "MacBook Pro 14\"", "C02X1234", true));
            if (!devices.existsById("iphone")) devices.save(new DeviceEntity("iphone", "demo", "iPhone 14 Pro", "F2LQ9876", false));
            if (!devices.existsById("asus")) devices.save(new DeviceEntity("asus", "demo", "ASUS ROG G15", "ROG2025", false));
        };
    }
}
