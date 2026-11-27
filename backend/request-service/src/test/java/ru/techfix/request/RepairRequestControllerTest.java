package ru.techfix.request;

import java.time.OffsetDateTime;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RepairRequestControllerTest {
    private final RepairRequestRepository repository = mock(RepairRequestRepository.class);
    private final RepairRequestController controller =
            new RepairRequestController(repository, mock(ReferenceClient.class),
                    mock(ru.techfix.security.AccessControl.class), mock(ScheduleClient.class),
                    mock(RequestOutboxRepository.class));

    @Test
    void cannotCompleteARequestBeforeWorkStarts() {
        RepairRequestEntity value = request();
        when(repository.findByPublicId(value.publicId)).thenReturn(Optional.of(value));

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> controller.changeStatus(value.publicId,
                        new RepairRequestController.StatusChange(RequestStatus.DONE)));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertEquals(RequestStatus.CONFIRMED, value.status);
        verify(repository, never()).save(any());
    }

    @Test
    void completingWorkRecordsClosureTime() {
        RepairRequestEntity value = request();
        value.status = RequestStatus.IN_PROGRESS;
        when(repository.findByPublicId(value.publicId)).thenReturn(Optional.of(value));
        when(repository.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        RepairRequestController.RequestView result = controller.changeStatus(value.publicId,
                new RepairRequestController.StatusChange(RequestStatus.DONE));

        assertEquals(RequestStatus.DONE, result.status());
        assertNotNull(result.closedAt());
    }

    private static RepairRequestEntity request() {
        return new RepairRequestEntity("request-1", "demo", "mac", "MacBook", "battery",
                "Замена аккумулятора", "lenina", "Филиал", OffsetDateTime.now().plusDays(1), null);
    }
}
