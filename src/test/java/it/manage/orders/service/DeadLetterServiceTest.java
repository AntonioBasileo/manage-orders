package it.manage.orders.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import it.manage.orders.config.JacksonConfig;
import it.manage.orders.dto.OrderDTO;
import it.manage.orders.entity.ManageOrdersDeadLetter;
import it.manage.orders.repository.DeadLetterRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.NoSuchElementException;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DeadLetterServiceTest {

    private final OrderService orderService = mock(OrderService.class);
    private final DeadLetterRepository repository = mock(DeadLetterRepository.class);
    private final DeadLetterService service = new DeadLetterService(
            new JacksonConfig().objectMapper(), orderService, repository, 5, Duration.ofDays(7));

    @Test
    void shouldSaveTheOrderAndMarkTheRecordAsProcessed() throws JsonProcessingException {
        var deadLetter = stored("{\"username\":\"mario\"}");
        deadLetter.setLastReprocessingError("previous");

        service.reprocess(1L);

        var order = ArgumentCaptor.forClass(OrderDTO.class);
        verify(orderService).saveOrder(order.capture(), isNull());
        assertThat(order.getValue().getUsername()).isEqualTo("mario");
        assertThat(deadLetter.getProcessed()).isTrue();
        assertThat(deadLetter.getLastReprocessingError()).isNull();
    }

    @Test
    void shouldReprocessWithTheKeyOfTheOriginalMessage() throws JsonProcessingException {
        stored("{\"username\":\"mario\"}").setOriginalKey("key-1");

        service.reprocess(1L);

        verify(orderService).saveOrder(any(OrderDTO.class), eq("key-1"));
    }

    @Test
    void shouldSkipARecordAlreadyProcessed() throws JsonProcessingException {
        stored("{\"username\":\"mario\"}").setProcessed(true);

        service.reprocess(1L);

        verifyNoInteractions(orderService);
    }

    @Test
    void shouldFailWithANonRetryableErrorWhenThePayloadIsMissing() {
        var deadLetter = stored(null);

        assertThatThrownBy(() -> service.reprocess(1L)).isInstanceOf(NoSuchElementException.class);
        assertThat(deadLetter.getProcessed()).isFalse();
        verifyNoInteractions(orderService);
    }

    @Test
    void shouldExhaustTheAttemptsOnANonRetryableError() {
        var deadLetter = stored("{}");

        service.registerFailure(1L, new NoSuchElementException("missing"));

        assertThat(deadLetter.getRetryCount()).isEqualTo(5);
        assertThat(deadLetter.getLastReprocessingError()).isEqualTo("missing");
        assertThat(deadLetter.getExceptionClass()).isEqualTo(NoSuchElementException.class.getName());
    }

    @Test
    void shouldNotConsumeAttemptsOnARecentInfrastructureFailure() {
        var deadLetter = stored("{}");
        deadLetter.setCreatedAt(LocalDateTime.now().minusDays(6));

        service.registerFailure(1L, new DataAccessResourceFailureException("db down"));

        assertThat(deadLetter.getRetryCount()).isZero();
        assertThat(deadLetter.getLastReprocessingError()).isEqualTo("db down");
    }

    @Test
    void shouldConsumeAttemptsOnAnOldInfrastructureFailure() {
        var deadLetter = stored("{}");
        deadLetter.setCreatedAt(LocalDateTime.now().minusDays(8));

        service.registerFailure(1L, new DataAccessResourceFailureException("db down"));

        assertThat(deadLetter.getRetryCount()).isEqualTo(1);
    }

    @Test
    void shouldConsumeOneAttemptOnOtherErrorsAndTolerateANullMessage() {
        var deadLetter = stored("{}");

        service.registerFailure(1L, new IllegalStateException());

        assertThat(deadLetter.getRetryCount()).isEqualTo(1);
        assertThat(deadLetter.getLastReprocessingError()).isNull();
    }

    @Test
    void shouldTruncateAndSanitizeTheStoredError() {
        var deadLetter = stored("{}");

        service.registerFailure(1L, new IllegalStateException("\u0000" + "x".repeat(300)));

        assertThat(deadLetter.getLastReprocessingError()).isEqualTo("x".repeat(255));
    }

    private ManageOrdersDeadLetter stored(String payload) {
        var deadLetter = ManageOrdersDeadLetter.builder()
                .id(1L)
                .deadLetterMessage(payload)
                .processed(false)
                .createdAt(LocalDateTime.now())
                .build();
        when(repository.findById(1L)).thenReturn(Optional.of(deadLetter));
        return deadLetter;
    }
}
