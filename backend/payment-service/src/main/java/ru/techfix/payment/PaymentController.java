package ru.techfix.payment;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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

@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {
    private final InvoiceRepository invoices;
    private final AccessControl access;
    private final PaymentProvider provider;
    private final RequestLookup requests;

    PaymentController(InvoiceRepository invoices, AccessControl access,
            PaymentProvider provider, RequestLookup requests) {
        this.invoices = invoices; this.access = access; this.provider = provider; this.requests = requests;
    }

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

    @GetMapping("/invoices/{id}")
    public InvoiceView get(@PathVariable String id) {
        Invoice invoice = find(id);
        access.requireOwnerOrStaff(invoice.customerId);
        return view(invoice);
    }

    @PostMapping("/invoices/{id}/pay")
    @Transactional
    public InvoiceView pay(@PathVariable String id) {
        Invoice invoice = invoices.findLocked(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Invoice not found"));
        access.requireOwnerOrStaff(invoice.customerId);
        if (invoice.status == InvoiceStatus.PAID) return view(invoice);
        String reference = provider.charge(invoice.id, invoice.amountCents);
        invoice.providerReference = reference;
        invoice.status = InvoiceStatus.PAID;
        invoice.paidAt = OffsetDateTime.now();
        return view(invoices.saveAndFlush(invoice));
    }

    private Invoice find(String id) {
        return invoices.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Invoice not found"));
    }
    private static InvoiceView view(Invoice n) {
        return new InvoiceView(n.id, n.requestId, n.customerId, n.laborCents, n.partsCents, n.amountCents,
                n.status, n.providerReference, n.paidAt);
    }

    public record NewInvoice(@NotBlank String requestId, @NotBlank String customerId,
            @Positive long laborCents, @PositiveOrZero long partsCents) {}
    public record InvoiceView(String id, String requestId, String customerId,
            long laborCents, long partsCents, long amountCents,
            InvoiceStatus status, String providerReference, OffsetDateTime paidAt) {}
}

enum InvoiceStatus { PENDING, PAID }

@Entity @Table(name = "invoices")
class Invoice {
    @Id String id;
    String requestId;
    String customerId;
    long laborCents;
    long partsCents;
    long amountCents;
    @Enumerated(EnumType.STRING) InvoiceStatus status;
    String providerReference;
    OffsetDateTime paidAt;
    @Version long version;
    protected Invoice() {}
    Invoice(String id, String requestId, String customerId,
            long laborCents, long partsCents, long amountCents) {
        this.id = id; this.requestId = requestId; this.customerId = customerId;
        this.laborCents = laborCents; this.partsCents = partsCents;
        this.amountCents = amountCents; this.status = InvoiceStatus.PENDING;
    }
}

interface InvoiceRepository extends JpaRepository<Invoice, String> {
    boolean existsByRequestId(String requestId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Invoice i where i.id = :id")
    java.util.Optional<Invoice> findLocked(String id);
}

interface PaymentProvider { String charge(String idempotencyKey, long amountCents); }

@Component
class ConfiguredPaymentProvider implements PaymentProvider {
    private final String url;
    private final String key;
    private final RestClient client;
    ConfiguredPaymentProvider(@Value("${techfix.provider-url:}") String url,
            @Value("${techfix.provider-key:}") String key) {
        this.url = url; this.key = key;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000); factory.setReadTimeout(5000);
        client = RestClient.builder().requestFactory(factory).build();
    }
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
    private record Charge(long amountCents, String currency) {}
    private record ProviderResult(String status, String reference) {}
}

@Component
class RequestLookup {
    private final RestClient client;
    private final TokenCodec tokens;
    RequestLookup(@Value("${techfix.request-url}") String url,
            @Value("${techfix.token-secret}") String secret) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000); factory.setReadTimeout(3000);
        client = RestClient.builder().baseUrl(url).requestFactory(factory).build();
        tokens = new TokenCodec(secret);
    }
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
    record RequestRef(String id, String customerId, String status) {}
}
