package it.manage.orders.scheduling;

import com.fasterxml.jackson.core.JsonProcessingException;
import it.manage.orders.entity.ManageOrdersDeadLetter;
import it.manage.orders.repository.DeadLetterRepository;
import it.manage.orders.service.DeadLetterService;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DltReprocessingServiceTest {

    private final DeadLetterRepository repository = mock(DeadLetterRepository.class);
    private final DeadLetterService deadLetterService = mock(DeadLetterService.class);
    private final DltReprocessingService job = new DltReprocessingService(repository, deadLetterService);

    @Test
    void shouldKeepGoingWhenARecordAndItsOutcomeRegistrationFail() throws JsonProcessingException {
        pending(1L, 2L, 3L);
        var processingError = new IllegalStateException("boom");
        doThrow(processingError).when(deadLetterService).reprocess(1L);
        doThrow(processingError).when(deadLetterService).reprocess(2L);
        doThrow(new IllegalStateException("db down")).when(deadLetterService).registerFailure(1L, processingError);

        job.reprocessPendingMessages();

        verify(deadLetterService).registerFailure(2L, processingError);
        verify(deadLetterService).reprocess(3L);
    }

    @Test
    void shouldDoNothingWithoutPendingRecords() {
        pending();

        job.reprocessPendingMessages();

        verifyNoInteractions(deadLetterService);
    }

    private void pending(Long... ids) {
        ReflectionTestUtils.setField(job, "maxAttempts", 5);
        ReflectionTestUtils.setField(job, "maxPerRun", 100);
        var records = List.of(ids).stream()
                .map(id -> ManageOrdersDeadLetter.builder().id(id).build())
                .toList();
        when(repository.findByProcessedFalseAndRetryCountLessThan(5, PageRequest.of(0, 100))).thenReturn(records);
    }
}
