package it.manage.orders.config.kafka;

import it.manage.orders.consumer.CustomKafkaListener;
import it.manage.orders.utility.NonRetryableExceptions;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.retrytopic.RetryTopicConfiguration;
import org.springframework.kafka.retrytopic.RetryTopicConfigurationBuilder;

/**
 * Configurazione della strategia di retry non bloccante per il topic degli ordini.
 * <p>
 * I record che falliscono vengono ripubblicati sui topic {@code -retry-<attesa in ms>}, uno per ogni
 * attesa del backoff esponenziale, e, esauriti i tentativi, sulla DLT, dove li raccoglie il DLT handler
 * del consumer. Le eccezioni di {@link NonRetryableExceptions} saltano i retry e vanno direttamente in
 * DLT, anche quando sono la causa di un'altra eccezione.
 *
 * @author Antonio Basileo
 */
@Configuration
public class KafkaRetryConfig {

    @Value("${spring.kafka.topics}")
    private String topicName;

    @Value("${spring.kafka.retry.max-attempts}")
    private int maxAttempts;

    @Value("${spring.kafka.retry.initial-interval-ms}")
    private long initialIntervalMs;

    @Value("${spring.kafka.retry.multiplier}")
    private double multiplier;

    @Value("${spring.kafka.retry.max-interval-ms}")
    private long maxIntervalMs;

    @Value("${spring.kafka.retry.retry-suffix:-retry}")
    private String retrySuffix;

    @Value("${spring.kafka.retry.dlt-suffix:-dlt}")
    private String dltSuffix;

    @Value("${spring.kafka.retry.auto-create-topics:true}")
    private boolean autoCreateTopics;

    @Value("${spring.kafka.retry.topic-partitions:1}")
    private Integer topicPartitions;

    @Value("${spring.kafka.retry.topic-replication-factor:-1}")
    private Short topicReplicationFactor;


    /**
     * Costruisce la configurazione retry/DLT per il topic di ingresso.
     * <p>
     * Le partizioni dei topic derivati vanno tenute allineate a quelle del topic di ingresso; la
     * creazione non riduce le partizioni di topic già esistenti.
     *
     * @param template template Kafka usato dal framework per pubblicare su topic retry e DLT
     * @return configurazione retry topic applicata al solo topic di ingresso
     */
    @Bean
    public RetryTopicConfiguration manageOrdersRetryConfig(
            @Qualifier("retryableTopicKafkaTemplate") KafkaTemplate<String, Object> template) {
        return RetryTopicConfigurationBuilder.newInstance()
                .dltHandlerMethod(CustomKafkaListener.BEAN_NAME, CustomKafkaListener.DLT_HANDLER_METHOD)
                .exponentialBackoff(initialIntervalMs, multiplier, maxIntervalMs)
                .maxAttempts(maxAttempts)
                .includeTopic(topicName)
                .notRetryOn(NonRetryableExceptions.CLASSES)
                .traversingCauses()
                .retryTopicSuffix(retrySuffix)
                .dltSuffix(dltSuffix)
                .autoCreateTopics(autoCreateTopics, topicPartitions, topicReplicationFactor)
                .create(template);
    }
}
