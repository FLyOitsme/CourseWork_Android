package ru.techfix.payment;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import ru.techfix.security.AccessControl;
import ru.techfix.security.TokenCodec;

/**
 * Управляет окончательной стоимостью ремонта и оплатой счёта.
 * Счёт создаёт сотрудник после завершения заявки; читать и оплачивать его
 * могут владелец, сотрудник и доверенный внутренний сервис.
 */
@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {
    private final InvoiceRepository invoices;
    private final AccessControl access;
    private final PaymentProvider provider;
    private final RequestLookup requests;

    /**
     * Подключает хранилище, проверку прав, провайдера и клиента заявок.
     * @param invoices хранилище счетов
     * @param access проверка Bearer-токена
     * @param provider локальный или внешний платёжный адаптер
     * @param requests клиент сервиса заявок
     */
    PaymentController(InvoiceRepository invoices, AccessControl access,
            PaymentProvider provider, RequestLookup requests) {
        this.invoices = invoices; this.access = access; this.provider = provider; this.requests = requests;
    }

    /**
     * Создаёт один счёт для завершённой заявки.
     * Проверяет владельца заявки и складывает стоимость работы и запчастей
     * через {@link Math#addExact(long, long)}, чтобы исключить переполнение.
     * @param input идентификаторы и составляющие стоимости в копейках
     * @return сохранённый счёт со статусом {@code PENDING}
     */
    @PostMapping("/invoices")
    public InvoiceView create(@Valid @RequestBody NewInvoice input) {
        access.require(TokenCodec.Role.STAFF);
        RequestLookup.RequestRef request = requests.get(input.requestId());
        if (!request.customerId().equals(input.customerId()) || !request.status().equals("DONE"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Request must be completed and owned by customer");
        if (invoices.existsByRequestId(input.requestId()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Invoice already exists");
        long total;
        try { total = Math.addExact(input.laborCents(), input.partsCents()); }
        catch (ArithmeticException error) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Amount overflow"); }
        try { return view(invoices.saveAndFlush(new Invoice(UUID.randomUUID().toString(), input.requestId(),
                input.customerId(), input.laborCents(), input.partsCents(), total))); }
        catch (DataIntegrityViolationException error) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Invoice already exists", error);
        }
    }

    /**
     * Возвращает счёт после проверки прав на данные клиента.
     * @param id идентификатор счёта
     * @return счёт и его состояние
     */
    @GetMapping("/invoices/{id}")
    public InvoiceView get(@PathVariable String id) {
        TokenCodec.Principal principal = access.principal();
        Invoice invoice = find(id);
        requireVisible(principal, invoice.customerId);
        return view(invoice);
    }

    /**
     * Показывает все счета сотруднику для контроля выставления и оплаты.
     * @return счета, упорядоченные по идентификатору заявки
     */
    @GetMapping("/invoices")
    public List<InvoiceView> allInvoices() {
        access.require(TokenCodec.Role.STAFF);
        return invoices.findAllByOrderByRequestIdAsc().stream()
                .map(PaymentController::view).toList();
    }

    /**
     * Выполняет оплату и фиксирует ссылку провайдера в одной транзакции.
     * Пессимистическая блокировка не даёт двум запросам одновременно вызвать
     * провайдера для одного счёта; повтор для оплаченного счёта идемпотентен.
     * @param id идентификатор счёта
     * @return оплаченный счёт
     */
    @PostMapping("/invoices/{id}/pay")
    @Transactional
    public InvoiceView pay(@PathVariable String id) {
        TokenCodec.Principal principal = access.principal();
        Invoice invoice = invoices.findLocked(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Invoice not found"));
        requireVisible(principal, invoice.customerId);
        if (invoice.status == InvoiceStatus.PAID) return view(invoice);
        String reference = provider.charge(invoice.publicId, invoice.amountCents);
        invoice.providerReference = reference;
        invoice.status = InvoiceStatus.PAID;
        invoice.paidAt = OffsetDateTime.now();
        return view(invoices.saveAndFlush(invoice));
    }

    /** Находит счёт или возвращает HTTP 404. */
    private Invoice find(String id) {
        return invoices.findByPublicId(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Invoice not found"));
    }
    /** Скрывает наличие чужого счёта от клиента, знающего его публичный ID. */
    private static void requireVisible(TokenCodec.Principal principal, String customerId) {
        if (principal.role() == TokenCodec.Role.CUSTOMER && !principal.subject().equals(customerId))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Invoice not found");
    }
    /** Преобразует сущность счёта в ответ API. */
    private static InvoiceView view(Invoice n) {
        return new InvoiceView(n.publicId, n.requestId, n.customerId, n.laborCents, n.partsCents, n.amountCents,
                n.status, n.providerReference, n.paidAt);
    }

    /**
     * Составляющие итоговой стоимости ремонта в копейках.
     * @param requestId идентификатор завершённой заявки
     * @param customerId идентификатор владельца заявки
     * @param laborCents стоимость работ в копейках
     * @param partsCents стоимость запчастей в копейках
     */
    public record NewInvoice(@NotBlank String requestId, @NotBlank String customerId,
            @Positive long laborCents, @PositiveOrZero long partsCents) {}
    /**
     * Счёт с рассчитанной суммой, статусом и ссылкой провайдера.
     * @param id публичный идентификатор счёта; внутренний ключ БД не сериализуется
     * @param requestId заявка, для которой выставлен счёт
     * @param customerId владелец заявки
     * @param laborCents стоимость работ в копейках
     * @param partsCents стоимость запчастей в копейках
     * @param amountCents итоговая стоимость в копейках
     * @param status состояние оплаты
     * @param providerReference ссылка внешнего или локального провайдера
     * @param paidAt время успешной оплаты или {@code null}
     */
    public record InvoiceView(String id, String requestId, String customerId,
            long laborCents, long partsCents, long amountCents,
            InvoiceStatus status, String providerReference, OffsetDateTime paidAt) {}
}

/** Состояния жизненного цикла счёта. */
enum InvoiceStatus { PENDING, PAID }

/** Счёт с внутренним ключом БД, публичным UUID и версией записи. */
@Entity @Table(name = "invoices")
class Invoice {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long internalId;
    @jakarta.persistence.Column(name = "public_id", nullable = false, unique = true) String publicId;
    String requestId;
    String customerId;
    long laborCents;
    long partsCents;
    long amountCents;
    @Enumerated(EnumType.STRING) InvoiceStatus status;
    String providerReference;
    OffsetDateTime paidAt;
    @Version long version;
    /** Создаёт счёт; пустой конструктор используется JPA. */
    protected Invoice() {}
    /** Создаёт счёт на работу и детали для завершённой заявки. */
    Invoice(String publicId, String requestId, String customerId,
            long laborCents, long partsCents, long amountCents) {
        this.publicId = publicId; this.requestId = requestId; this.customerId = customerId;
        this.laborCents = laborCents; this.partsCents = partsCents;
        this.amountCents = amountCents; this.status = InvoiceStatus.PENDING;
    }
}

/** Запросы счетов, включая чтение с блокировкой перед оплатой. */
interface InvoiceRepository extends JpaRepository<Invoice, Long> {
    /** Находит счёт по публичному идентификатору, доступному через API. */
    java.util.Optional<Invoice> findByPublicId(String publicId);
    /** Возвращает счета, упорядоченные по идентификатору заявки. */
    List<Invoice> findAllByOrderByRequestIdAsc();
    /** Проверяет, что для заявки ещё не создан счёт. */
    boolean existsByRequestId(String requestId);
    /** Загружает счёт с блокировкой строки до завершения транзакции. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Invoice i where i.publicId = :id")
    java.util.Optional<Invoice> findLocked(String id);
}

/** Контракт списания денег с идемпотентным ключом счёта. */
interface PaymentProvider { String charge(String idempotencyKey, long amountCents); }

/**
 * Выбирает локальный тестовый режим либо отправку во внешний HTTP API.
 * Адрес и ключ провайдера задаются конфигурацией сервиса.
 */
@Component
class ConfiguredPaymentProvider implements PaymentProvider {
    private final String url;
    private final String key;
    private final RestClient client;
    /** Настраивает провайдера и сетевые таймауты. */
    ConfiguredPaymentProvider(@Value("${techfix.provider-url:}") String url,
            @Value("${techfix.provider-key:}") String key) {
        this.url = url; this.key = key;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000); factory.setReadTimeout(5000);
        client = RestClient.builder().requestFactory(factory).build();
    }
    /**
     * Отправляет сумму в копейках с ключом идемпотентности.
     * Пустой URL включает локальный режим без реального списания.
     * @param idempotencyKey идентификатор счёта
     * @param amountCents сумма в копейках
     * @return ссылка провайдера на успешную операцию
     */
    public String charge(String idempotencyKey, long amountCents) {
        if (url.isBlank()) return "local-" + idempotencyKey;
        if (key.isBlank()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "Payment provider key is missing");
        try {
            ProviderResult result = client.post().uri(url).header("X-Api-Key", key)
                    .header("Idempotency-Key", idempotencyKey)
                    .body(new Charge(amountCents, "RUB")).retrieve().body(ProviderResult.class);
            if (result == null || !"PAID".equals(result.status()) || result.reference() == null)
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Provider did not confirm payment");
            return result.reference();
        } catch (RestClientException error) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Payment provider failed", error);
        }
    }
    /** Тело запроса внешнего провайдера. */
    private record Charge(long amountCents, String currency) {}
    /** Подтверждение операции внешним провайдером. */
    private record ProviderResult(String status, String reference) {}
}

/** Проверяет заявку через HTTP перед выставлением счёта. */
@Component
class RequestLookup {
    private final RestClient client;
    private final TokenCodec tokens;
    /** Настраивает адрес сервиса заявок и подпись служебного токена. */
    RequestLookup(@Value("${techfix.request-url}") String url,
            @Value("${techfix.token-secret}") String secret) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000); factory.setReadTimeout(3000);
        client = RestClient.builder().baseUrl(url).requestFactory(factory).build();
        tokens = new TokenCodec(secret);
    }
    /**
     * Загружает клиента и статус заявки.
     * @param id идентификатор заявки
     * @return минимальные данные для проверки счёта
     */
    RequestRef get(String id) {
        try {
            RequestRef result = client.get().uri("/api/v1/requests/{id}", id)
                    .headers(headers -> headers.setBearerAuth(tokens.issue(
                            "payment-service", TokenCodec.Role.SERVICE, 60)))
                    .retrieve().body(RequestRef.class);
            if (result == null) throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
            return result;
        } catch (RestClientException error) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Request lookup failed", error);
        }
    }
    /** Поля заявки, необходимые для проверки владельца и завершения. */
    record RequestRef(String id, String customerId, String status) {}
}
