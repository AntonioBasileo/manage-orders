package it.manage.orders.config.kafka;

import it.manage.orders.utility.CustomDeserializer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.Deserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.kafka.autoconfigure.KafkaConfigBuilder;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.support.serializer.DelegatingByTopicDeserializer;
import org.springframework.kafka.support.serializer.ErrorHandlingDeserializer;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Configurazione del consumer Kafka degli ordini.
 * <p>
 * Parte dalle proprietà standard {@code spring.kafka.*} esposte da {@link KafkaProperties} e applica
 * gli override operativi del servizio: conferma degli offset gestita da Spring Kafka, lettura da
 * {@code earliest} in assenza di offset e parametri di riconnessione.
 * <p>
 * I deserializzatori sono incapsulati in {@link ErrorHandlingDeserializer}, così che un payload
 * illeggibile venga instradato in DLT invece di bloccare il polling. Il topic DLT viene invece letto
 * come {@code byte[]}: un messaggio illeggibile fallirebbe di nuovo la deserializzazione e non
 * arriverebbe mai al DLT handler.
 * <p>
 * La strategia di retry e DLT è definita separatamente in {@link KafkaRetryConfig}.
 *
 * @author Antonio Basileo
 */
@Configuration
public class KafkaConsumerConfig {

    private final KafkaProperties kafkaProperties;
    private final CustomDeserializer customDeserializer;

    @Value("${spring.kafka.bootstrap-servers}")
    private List<String> kafkaBootstrapServers;

    @Value("${spring.kafka.consumer.group-id}")
    private String groupId;

    @Value("${spring.kafka.consumer.reconnect-backoff-ms}")
    private long reconnectBackoffMs;

    @Value("${spring.kafka.consumer.reconnect-backoff-max-ms}")
    private long reconnectBackoffMaxMs;

    @Value("${spring.kafka.consumer.socket-connection-setup-timeout-ms}")
    private long socketConnectionSetupTimeoutMs;

    @Value("${spring.kafka.consumer.socket-connection-setup-timeout-max-ms}")
    private long socketConnectionSetupTimeoutMaxMs;

    @Value("${spring.kafka.consumer.max-poll-records}")
    private int maxPollRecords;

    @Value("${spring.kafka.consumer.concurrency}")
    private int concurrency;

    @Value("${spring.kafka.listener.auto-startup:true}")
    private boolean autoStartup;

    @Value("${spring.kafka.topics}")
    private String topicName;

    @Value("${spring.kafka.retry.dlt-suffix:-dlt}")
    private String dltSuffix;


    public KafkaConsumerConfig(KafkaProperties kafkaProperties, CustomDeserializer customDeserializer) {
        this.kafkaProperties = kafkaProperties;
        this.customDeserializer = customDeserializer;
    }

    /**
     * Costruisce la mappa finale delle proprietà del consumer.
     *
     * @return proprietà del consumer comprensive degli override operativi
     */
    public Map<String, Object> consumerConfigs() {
        Map<String, Object> props = KafkaConfigBuilder.of(kafkaProperties).consumer().build();

        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaBootstrapServers);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
        props.put(ConsumerConfig.RECONNECT_BACKOFF_MS_CONFIG, reconnectBackoffMs);
        props.put(ConsumerConfig.RECONNECT_BACKOFF_MAX_MS_CONFIG, reconnectBackoffMaxMs);
        props.put(ConsumerConfig.SOCKET_CONNECTION_SETUP_TIMEOUT_MS_CONFIG, socketConnectionSetupTimeoutMs);
        props.put(ConsumerConfig.SOCKET_CONNECTION_SETUP_TIMEOUT_MAX_MS_CONFIG, socketConnectionSetupTimeoutMaxMs);
        props.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, maxPollRecords);
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");

        return props;
    }

    /**
     * Crea la factory dei listener container, referenziata dal {@code @KafkaListener} del consumer e
     * riutilizzata da Spring Kafka per i listener dei topic di retry e DLT.
     *
     * @return factory per listener a singolo record
     */
    @Bean("manageOrdersListenerContainerFactory")
    public ConcurrentKafkaListenerContainerFactory<String, Object> listenerContainerFactory() {
        var factory = new ConcurrentKafkaListenerContainerFactory<String, Object>();
        factory.setConcurrency(concurrency);
        factory.setBatchListener(false);
        factory.setAutoStartup(autoStartup);
        factory.setConsumerFactory(consumerFactory());

        return factory;
    }

    /**
     * Crea la factory da cui Spring Kafka istanzia i consumer runtime.
     *
     * @return factory configurata con {@link #consumerConfigs()}
     */
    @Bean
    public ConsumerFactory<String, Object> consumerFactory() {
        return new DefaultKafkaConsumerFactory<>(
                consumerConfigs(),
                new ErrorHandlingDeserializer<>(new StringDeserializer()),
                new ErrorHandlingDeserializer<>(valueDeserializer()));
    }

    // Il topic DLT viene letto come byte grezzi, tutti gli altri come OrderDTO
    private Deserializer<Object> valueDeserializer() {
        return new DelegatingByTopicDeserializer(
                Map.of(Pattern.compile(Pattern.quote(topicName + dltSuffix)), new ByteArrayDeserializer()),
                customDeserializer);
    }
}
