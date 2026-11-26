package ru.techfix.request;

import java.time.OffsetDateTime;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import ru.techfix.security.TokenCodec;

@Component
class ScheduleClient {
    private final RestClient client;
    private final TokenCodec tokens;

    ScheduleClient(@Value("${techfix.schedule-url}") String url,
            @Value("${techfix.token-secret}") String secret) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000); factory.setReadTimeout(3000);
        client = RestClient.builder().baseUrl(url).requestFactory(factory).build();
        tokens = new TokenCodec(secret);
    }

    void reserve(String requestId, String branchId, OffsetDateTime visitAt) {
        try {
            client.post().uri("/api/v1/schedule/reservations")
                    .headers(headers -> headers.setBearerAuth(serviceToken()))
                    .body(new Reservation(requestId, branchId, visitAt)).retrieve().toBodilessEntity();
        } catch (RestClientResponseException error) {
            if (error.getStatusCode().value() == 409)
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Slot already booked", error);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Schedule unavailable", error);
        } catch (RestClientException error) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Schedule unavailable", error);
        }
    }

    void release(String requestId) {
        try {
            client.delete().uri("/api/v1/schedule/reservations/{id}", requestId)
                    .headers(headers -> headers.setBearerAuth(serviceToken()))
                    .retrieve().toBodilessEntity();
        } catch (RestClientException error) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Schedule unavailable", error);
        }
    }

    private String serviceToken() { return tokens.issue("request-service", TokenCodec.Role.SERVICE, 60); }
    private record Reservation(String requestId, String branchId, OffsetDateTime visitAt) {}
}
