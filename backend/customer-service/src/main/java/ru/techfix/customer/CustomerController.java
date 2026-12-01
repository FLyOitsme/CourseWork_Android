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

/** Управляет профилями клиентов и принадлежащими им устройствами. */
@RestController
@RequestMapping("/api/v1/customers")
public class CustomerController {
    private final CustomerRepository customers;
    private final DeviceRepository devices;
    private final AccessControl access;

    /** Подключает хранилища и проверку прав доступа. */
    CustomerController(CustomerRepository customers, DeviceRepository devices, AccessControl access) {
        this.customers = customers;
        this.devices = devices;
        this.access = access;
    }

    /**
     * Возвращает все профили сотруднику для административного поиска клиента.
     * Сортировка по имени делает вывод консольного приложения предсказуемым.
     * @return профили клиентов по алфавиту
     */
    @GetMapping
    public List<CustomerView> allCustomers() {
        access.require(TokenCodec.Role.STAFF);
        return customers.findAllByOrderByNameAsc().stream().map(CustomerController::view).toList();
    }

    /**
     * Возвращает профиль владельцу, сотруднику или внутреннему сервису.
     * @param customerId идентификатор клиента
     * @return данные профиля
     */
    @GetMapping("/{customerId}")
    public CustomerView customer(@PathVariable String customerId) {
        access.requireOwnerOrStaff(customerId);
        return view(findCustomer(customerId));
    }

    /**
     * Создаёт профиль с идентификатором из токена клиента.
     * @param input данные нового профиля
     * @return ответ HTTP 201 с созданным профилем
     */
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

    /**
     * Возвращает устройства указанного клиента по названию модели.
     * @param customerId идентификатор владельца
     * @return список его устройств
     */
    @GetMapping("/{customerId}/devices")
    public List<DeviceView> devices(@PathVariable String customerId) {
        access.requireOwnerOrStaff(customerId);
        findCustomer(customerId);
        return devices.findByCustomerIdOrderByModelAsc(customerId).stream().map(CustomerController::view).toList();
    }

    /**
     * Возвращает устройство только в пределах профиля его владельца.
     * @param customerId идентификатор владельца
     * @param deviceId идентификатор устройства
     * @return найденное устройство
     */
    @GetMapping("/{customerId}/devices/{deviceId}")
    public DeviceView device(@PathVariable String customerId, @PathVariable String deviceId) {
        access.requireOwnerOrStaff(customerId);
        findCustomer(customerId);
        return view(devices.findByIdAndCustomerId(deviceId, customerId)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Device not found")));
    }

    /**
     * Добавляет устройство к существующему профилю клиента.
     * @param customerId идентификатор владельца
     * @param input модель, серийный номер и признак основного устройства
     * @return HTTP 201 и сохранённое устройство
     */
    @PostMapping("/{customerId}/devices")
    public ResponseEntity<DeviceView> createDevice(@PathVariable String customerId,
            @Valid @RequestBody NewDevice input) {
        access.requireOwnerOrStaff(customerId);
        findCustomer(customerId);
        DeviceEntity saved = devices.save(new DeviceEntity(UUID.randomUUID().toString(), customerId,
                input.model().trim(), input.serial() == null ? "" : input.serial().trim(),
                Boolean.TRUE.equals(input.primary())));
        return ResponseEntity.created(URI.create("/api/v1/customers/" + customerId + "/devices/" + saved.id))
                .body(view(saved));
    }

    /** Находит профиль или возвращает HTTP 404. */
    private CustomerEntity findCustomer(String id) {
        return customers.findById(id)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Customer not found"));
    }

    /** Создаёт ответ API из сущности клиента. */
    private static CustomerView view(CustomerEntity value) {
        return new CustomerView(value.id, value.name, value.phone, value.clientSince, value.balance);
    }

    /** Создаёт ответ API из сущности устройства. */
    private static DeviceView view(DeviceEntity value) {
        return new DeviceView(value.id, value.customerId, value.model, value.serial, value.primaryDevice);
    }

    /**
     * Сведения о клиенте, доступные в API.
     * @param id идентификатор клиента
     * @param name отображаемое имя
     * @param phone контактный телефон
     * @param clientSince год начала обслуживания
     * @param balance бонусный баланс
     */
    public record CustomerView(String id, String name, String phone, int clientSince, int balance) {}
    /**
     * Устройство с признаком основного устройства.
     * @param id идентификатор устройства
     * @param customerId идентификатор владельца
     * @param model название модели
     * @param serial необязательный серийный номер
     * @param primary признак основного устройства
     */
    public record DeviceView(String id, String customerId, String model, String serial, boolean primary) {}
    /**
     * Данные для создания профиля клиента.
     * @param name имя клиента
     * @param phone контактный телефон
     * @param clientSince год начала обслуживания
     */
    public record NewCustomer(@NotBlank String name, @NotBlank String phone, @Min(2000) int clientSince) {}
    /**
     * Данные для добавления устройства.
     * @param model название модели
     * @param serial необязательный серийный номер
     * @param primary необязательный признак основного устройства
     */
    public record NewDevice(@NotBlank String model, String serial, Boolean primary) {}
}

/** Профиль клиента в базе данных. */
@Entity @Table(name = "customers")
class CustomerEntity {
    @Id String id;
    String name;
    String phone;
    int clientSince;
    int balance;
    /** Создаёт запись клиента; пустой конструктор используется JPA. */
    protected CustomerEntity() {}
    /** Создаёт профиль клиента с датой начала обслуживания и балансом. */
    CustomerEntity(String id, String name, String phone, int clientSince, int balance) {
        this.id = id; this.name = name; this.phone = phone;
        this.clientSince = clientSince; this.balance = balance;
    }
}

/** Устройство, привязанное к профилю клиента. */
@Entity @Table(name = "devices")
class DeviceEntity {
    @Id String id;
    String customerId;
    String model;
    String serial;
    boolean primaryDevice;
    /** Создаёт запись устройства; пустой конструктор используется JPA. */
    protected DeviceEntity() {}
    /** Привязывает устройство к клиенту и сохраняет модель и серийный номер. */
    DeviceEntity(String id, String customerId, String model, String serial, boolean primaryDevice) {
        this.id = id; this.customerId = customerId; this.model = model;
        this.serial = serial; this.primaryDevice = primaryDevice;
    }
}

/** Операции чтения и сохранения профилей. */
interface CustomerRepository extends JpaRepository<CustomerEntity, String> {
    /** Возвращает клиентов, упорядоченных по имени. */
    List<CustomerEntity> findAllByOrderByNameAsc();
}
/** Запросы устройств с ограничением по владельцу. */
interface DeviceRepository extends JpaRepository<DeviceEntity, String> {
    /** Возвращает устройства клиента, упорядоченные по модели. */
    List<DeviceEntity> findByCustomerIdOrderByModelAsc(String customerId);
    /** Находит устройство только в пределах указанного клиента. */
    java.util.Optional<DeviceEntity> findByIdAndCustomerId(String id, String customerId);
}

/** Добавляет демонстрационный профиль и устройства, если их ещё нет. */
@org.springframework.context.annotation.Configuration
class CustomerSeed {
    /** Создаёт стартовые данные без замены существующих записей. */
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
