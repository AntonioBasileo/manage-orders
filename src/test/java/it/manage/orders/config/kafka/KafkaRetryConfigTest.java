package it.manage.orders.config.kafka;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.retrytopic.DestinationTopic;
import org.springframework.kafka.retrytopic.RetryTopicConfiguration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Verifica la topologia prodotta con i valori di produzione, senza broker.
 */
class KafkaRetryConfigTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(KafkaRetryConfig.class)
            .withBean("retryableTopicKafkaTemplate", KafkaTemplate.class, () -> mock(KafkaTemplate.class))
            .withPropertyValues(
                    "spring.kafka.topics=topic-orders",
                    "spring.kafka.retry.max-attempts=5",
                    "spring.kafka.retry.initial-interval-ms=5000",
                    "spring.kafka.retry.multiplier=2.0",
                    "spring.kafka.retry.max-interval-ms=60000");

    @Test
    void shouldBuildExponentialRetryTopicsFollowedByTheDlt() {
        contextRunner.run(context -> {
            var configuration = context.getBean(RetryTopicConfiguration.class);
            var topics = configuration.getDestinationTopicProperties();

            assertThat(topics.stream().filter(DestinationTopic.Properties::isRetryTopic))
                    .extracting(DestinationTopic.Properties::delay)
                    .containsExactly(5000L, 10000L, 20000L, 40000L);
            assertThat(topics).extracting(DestinationTopic.Properties::suffix)
                    .containsExactly("", "-retry-5000", "-retry-10000", "-retry-20000", "-retry-40000", "-dlt");
            assertThat(configuration.hasConfigurationForTopics(new String[]{"topic-orders"})).isTrue();
            assertThat(configuration.hasConfigurationForTopics(new String[]{"other-topic"})).isFalse();
        });
    }
}
