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

/** Отправляет команды бронирования в сервис расписания. */
@Component
class ScheduleClient {
    private final RestClient client;
    private final TokenCodec tokens;

    /** Настраивает HTTP-клиент расписания и подпись служебных токенов. */
    ScheduleClient(@Value("${techfix.schedule-url}") String url,
            @Value("${techfix.token-secret}") String secret) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000); factory.setReadTimeout(3000);
        client = RestClient.builder().baseUrl(url).requestFactory(factory).build();
        tokens = new TokenCodec(secret);
    }

    /**
     * Бронирует интервал для заявки.
     * @throws ResponseStatusException с HTTP 409 для занятого интервала
     */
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

    /** Освобождает интервал при отмене заявки или компенсации ошибки. */
    void release(String requestId) {
        try {
            client.delete().uri("/api/v1/schedule/reservations/{id}", requestId)
                    .headers(headers -> headers.setBearerAuth(serviceToken()))
                    .retrieve().toBodilessEntity();
        } catch (RestClientException error) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Schedule unavailable", error);
        }
    }

    /** Выдаёт короткий токен роли внутреннего сервиса. */
    private String serviceToken() { return tokens.issue("request-service", TokenCodec.Role.SERVICE, 60); }
    /** Данные команды бронирования для API расписания. */
    private record Reservation(String requestId, String branchId, OffsetDateTime visitAt) {}
}
