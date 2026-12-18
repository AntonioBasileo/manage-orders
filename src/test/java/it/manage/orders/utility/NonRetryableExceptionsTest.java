package it.manage.orders.utility;

import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import org.apache.kafka.common.errors.SerializationException;
import org.apache.kafka.common.errors.TimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.transaction.CannotCreateTransactionException;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.time.format.DateTimeParseException;
import java.util.NoSuchElementException;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class NonRetryableExceptionsTest {

    static Stream<Throwable> deterministicErrors() {
        return Stream.of(
                new NoSuchElementException(),
                new NumberFormatException(),
                new DateTimeParseException("x", "x", 0),
                new SerializationException("x"),
                new MessageConversionException("x"),
                new ClassCastException(),
                new JsonParseException((JsonParser) null, "x"),
                MismatchedInputException.from((JsonParser) null, String.class, "x"),
                new RuntimeException(new IllegalStateException(new NoSuchElementException())));
    }

    static Stream<Throwable> infrastructureErrors() {
        return Stream.of(
                new QueryTimeoutException("x"),
                new DataAccessResourceFailureException("x"),
                new CannotCreateTransactionException("x"),
                new ConnectException(),
                new SocketTimeoutException(),
                new UnknownHostException(),
                new TimeoutException("x"),
                new RuntimeException(new ConnectException()),
                // l'infrastruttura prevale sia quando avvolge sia quando è avvolta
                new SerializationException("x", new ConnectException()),
                new DataAccessResourceFailureException("x", new NoSuchElementException()));
    }

    @ParameterizedTest
    @MethodSource("deterministicErrors")
    void shouldNotRetryDeterministicErrors(Throwable error) {
        assertThat(NonRetryableExceptions.matches(error)).isTrue();
        assertThat(NonRetryableExceptions.isInfrastructureFailure(error)).isFalse();
    }

    @ParameterizedTest
    @MethodSource("infrastructureErrors")
    void shouldRetryInfrastructureErrors(Throwable error) {
        assertThat(NonRetryableExceptions.matches(error)).isFalse();
        assertThat(NonRetryableExceptions.isInfrastructureFailure(error)).isTrue();
    }

    @Test
    void shouldRetryGenericBusinessErrors() {
        var soldOut = new IllegalArgumentException("sold out");

        assertThat(NonRetryableExceptions.matches(soldOut)).isFalse();
        assertThat(NonRetryableExceptions.isInfrastructureFailure(soldOut)).isFalse();
    }

    @Test
    @Timeout(5)
    void shouldTerminateOnCyclicCauseChain() {
        var first = new RuntimeException("first");
        var second = new RuntimeException("second", first);
        first.initCause(second);

        assertThat(NonRetryableExceptions.matches(first)).isFalse();
        assertThat(NonRetryableExceptions.isInfrastructureFailure(first)).isFalse();
    }
}
