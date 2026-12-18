package it.manage.orders.health;

import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Status;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KafkaListenerContainerHealthIndicatorTest {

    private final KafkaListenerEndpointRegistry registry = mock(KafkaListenerEndpointRegistry.class);
    private final KafkaListenerContainerHealthIndicator indicator =
            new KafkaListenerContainerHealthIndicator(registry);

    @Test
    void shouldBeUpWhenEveryContainerIsRunning() {
        var containers = List.of(container(true), container(true));
        when(registry.getAllListenerContainers()).thenReturn(containers);

        assertThat(indicator.health().getStatus()).isEqualTo(Status.UP);
    }

    @Test
    void shouldBeDownWhenAnyContainerIsStopped() {
        var containers = List.of(container(true), container(false));
        when(registry.getAllListenerContainers()).thenReturn(containers);

        assertThat(indicator.health().getStatus()).isEqualTo(Status.DOWN);
    }

    private static MessageListenerContainer container(boolean running) {
        var container = mock(MessageListenerContainer.class);
        when(container.isRunning()).thenReturn(running);
        return container;
    }
}
