package it.manage.orders.consumer;

import it.manage.orders.config.JacksonConfig;
import it.manage.orders.dto.OrderDTO;
import it.manage.orders.entity.ManageOrdersDeadLetter;
import it.manage.orders.repository.DeadLetterRepository;
import it.manage.orders.service.OrderService;
import it.manage.orders.utility.DltPayloadUtils;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.util.NoSuchElementException;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class CustomKafkaListenerTest {

    private static final int MAX_ATTEMPTS = 5;

    private final OrderService orderService = mock(OrderService.class);
    private final DeadLetterRepository repository = mock(DeadLetterRepository.class);
    private final CustomKafkaListener listener = new CustomKafkaListener(
            new JacksonConfig().objectMapper(), orderService, repository, MAX_ATTEMPTS);

    @Test
    void shouldDelegateTheOrderToTheService() {
        var order = new OrderDTO();

        listener.consume(new ConsumerRecord<>("topic-orders", 0, 0, "k", order));

        verify(orderService).saveOrder(order, "k");
    }

    @Test
    void shouldIgnoreTombstone() {
        listener.consume(new ConsumerRecord<>("topic-orders", 0, 0, "k", null));

        verifyNoInteractions(orderService, repository);
    }

    @Test
    void shouldPropagateProcessingErrorsToTheRetryMechanism() {
        var order = new OrderDTO();
        doThrow(new NoSuchElementException()).when(orderService).saveOrder(order, "k");

        assertThatThrownBy(() -> listener.consume(new ConsumerRecord<>("topic-orders", 0, 0, "k", order)))
                .isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void shouldStoreReadableDeadLetterAsJsonWithItsMetadata() {
        String json = "{\"username\":\"mario\"}";

        var saved = handleDlt(json.getBytes(UTF_8));

        assertThat(saved.getDeadLetterMessage()).isEqualTo(json);
        assertThat(saved.getRetryCount()).isZero();
        assertThat(saved.getProcessed()).isFalse();
        assertThat(saved.getOriginalKey()).isEqualTo("key");
        assertThat(saved.getReceivedTopic()).isEqualTo("topic-orders-dlt");
        assertThat(saved.getOriginalTopic()).isEqualTo("topic-orders");
        assertThat(saved.getOriginalPartition()).isZero();
        assertThat(saved.getOriginalOffset()).isEqualTo(7L);
        assertThat(saved.getExceptionClass()).isEqualTo("java.lang.IllegalStateException");
        assertThat(saved.getExceptionMessage()).isEqualTo("stacktrace");
    }

    @Test
    void shouldStoreUnreadableDeadLetterAsBase64AndExhaustItsAttempts() {
        byte[] content = {0, -1, 'a', 0};

        var saved = handleDlt(content);

        assertThat(saved.getDeadLetterMessage()).isEqualTo(DltPayloadUtils.toBase64(content));
        assertThat(saved.getRetryCount()).isEqualTo(MAX_ATTEMPTS);
    }

    @Test
    void shouldTreatJsonWithUnknownFieldsAsUnreadable() {
        byte[] content = "{\"unknown\":1}".getBytes(UTF_8);

        var saved = handleDlt(content);

        assertThat(saved.getDeadLetterMessage()).isEqualTo(DltPayloadUtils.toBase64(content));
        assertThat(saved.getRetryCount()).isEqualTo(MAX_ATTEMPTS);
    }

    @Test
    void shouldExhaustTheAttemptsOfAnEmptyDeadLetter() {
        var saved = handleDlt(null);

        assertThat(saved.getDeadLetterMessage()).isNull();
        assertThat(saved.getRetryCount()).isEqualTo(MAX_ATTEMPTS);
    }

    @Test
    void shouldTruncateTheTextColumnsOfADeadLetter() {
        listener.handleDltMessage(new ConsumerRecord<>("topic-orders-dlt", 0, 0, "k".repeat(300), null),
                "topic-orders-dlt", null, null, null, "e".repeat(300), null);

        var captor = ArgumentCaptor.forClass(ManageOrdersDeadLetter.class);
        verify(repository).save(captor.capture());
        assertThat(captor.getValue().getOriginalKey()).isEqualTo("k".repeat(255));
        assertThat(captor.getValue().getExceptionClass()).isEqualTo("e".repeat(255));
    }

    @Test
    void shouldWaitBeforeRethrowingAFailedDeadLetterSave() {
        ReflectionTestUtils.setField(listener, "saveFailureBackoffMs", 200L);
        var failure = new DataAccessResourceFailureException("db down");
        doThrow(failure).when(repository).save(any());
        long start = System.nanoTime();

        assertThatThrownBy(() -> handleDlt(null)).isSameAs(failure);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(200));
    }

    private ManageOrdersDeadLetter handleDlt(byte[] value) {
        listener.handleDltMessage(new ConsumerRecord<>("topic-orders-dlt", 0, 0, "key", value),
                "topic-orders-dlt", "topic-orders", 0, 7L, "java.lang.IllegalStateException", "stack\u0000trace");

        var captor = ArgumentCaptor.forClass(ManageOrdersDeadLetter.class);
        verify(repository).save(captor.capture());
        return captor.getValue();
    }
}
