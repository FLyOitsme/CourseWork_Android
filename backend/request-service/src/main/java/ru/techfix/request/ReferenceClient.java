package ru.techfix.request;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import ru.techfix.security.TokenCodec;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

@Component
class ReferenceClient {
    private final RestClient customers;
    private final RestClient catalog;
    private final TokenCodec tokens;

    ReferenceClient(@Value("${techfix.customer-url}") String customerUrl,
            @Value("${techfix.catalog-url}") String catalogUrl,
            @Value("${techfix.token-secret}") String secret) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000);
        factory.setReadTimeout(3000);
        this.customers = RestClient.builder().baseUrl(customerUrl).requestFactory(factory).build();
        this.catalog = RestClient.builder().baseUrl(catalogUrl).requestFactory(factory).build();
        this.tokens = new TokenCodec(secret);
    }

    void requireCustomer(String id) {
        read(customers, "/api/v1/customers/{id}", CustomerRef.class, id);
    }

    DeviceRef requireDevice(String customerId, String deviceId) {
        return read(customers, "/api/v1/customers/{customerId}/devices/{deviceId}",
                DeviceRef.class, customerId, deviceId);
    }

    ServiceRef requireService(String id) {
        return read(catalog, "/api/v1/services/{id}", ServiceRef.class, id);
    }

    BranchRef requireBranch(String id) {
        return read(catalog, "/api/v1/branches/{id}", BranchRef.class, id);
    }

    private <T> T read(RestClient client, String path, Class<T> type, Object... ids) {
        try {
            T value = client.get().uri(path, ids).headers(headers ->
                    headers.setBearerAuth(tokens.issue("request-service", TokenCodec.Role.SERVICE, 60)))
                    .retrieve().body(type);
            if (value == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "Empty reference response");
            return value;
        } catch (RestClientResponseException error) {
            if (error.getStatusCode().value() == 404)
                throw new ResponseStatusException(BAD_REQUEST, "Unknown customer, device, service or branch", error);
            throw new ResponseStatusException(SERVICE_UNAVAILABLE, "Reference service unavailable", error);
        } catch (RestClientException error) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE, "Reference service unavailable", error);
        }
    }

    record CustomerRef(String id) {}
    record DeviceRef(String id, String model) {}
    record ServiceRef(String id, String name) {}
    record BranchRef(String id, String name) {}
}
