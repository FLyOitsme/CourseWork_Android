package ru.techfix.request;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

@Component
class ReferenceClient {
    private final RestClient customers;
    private final RestClient catalog;

    ReferenceClient(@Value("${techfix.customer-url}") String customerUrl,
            @Value("${techfix.catalog-url}") String catalogUrl) {
        this.customers = RestClient.create(customerUrl);
        this.catalog = RestClient.create(catalogUrl);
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

    private static <T> T read(RestClient client, String path, Class<T> type, Object... ids) {
        try {
            T value = client.get().uri(path, ids).retrieve().body(type);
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
