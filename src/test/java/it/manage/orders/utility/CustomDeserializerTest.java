package it.manage.orders.utility;

import it.manage.orders.config.JacksonConfig;
import org.apache.kafka.common.errors.SerializationException;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CustomDeserializerTest {

    private final CustomDeserializer deserializer = new CustomDeserializer(new JacksonConfig().objectMapper());

    @Test
    void shouldReadSnakeCaseOrder() {
        var order = deserializer.deserialize("t", "{\"username\":\"mario\",\"total_amount\":3.50}".getBytes(UTF_8));

        assertThat(order.getUsername()).isEqualTo("mario");
        assertThat(order.getTotalAmount()).isEqualByComparingTo("3.50");
    }

    @Test
    void shouldReturnNullForTombstone() {
        assertThat(deserializer.deserialize("t", null)).isNull();
    }

    @Test
    void shouldKeepTheParsingErrorAsCause() {
        assertThatThrownBy(() -> deserializer.deserialize("t", "nope".getBytes(UTF_8)))
                .isInstanceOf(SerializationException.class)
                .hasCauseInstanceOf(com.fasterxml.jackson.core.JacksonException.class);
    }
}
