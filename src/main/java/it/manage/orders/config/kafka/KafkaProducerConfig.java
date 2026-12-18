package it.manage.orders.config.kafka;

import it.manage.orders.dto.OrderDTO;
import it.manage.orders.utility.CustomSerializer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.Serializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.kafka.autoconfigure.KafkaConfigBuilder;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.support.serializer.DelegatingByTypeSerializer;

import java.util.List;
import java.util.Map;

/**
 * Configurazione dei producer Kafka del servizio.
 * <p>
 * Sono definiti due producer distinti:
 * <ul>
 *   <li>{@code kafkaTemplate}, con cui {@code OrderService} pubblica gli ordini sul topic principale;</li>
 *   <li>{@code retryableTopicKafkaTemplate}, con cui Spring Kafka ripubblica i record falliti sui topic
 *       di retry e DLT gestiti da {@link KafkaRetryConfig}.</li>
 * </ul>
 * Le proprietà {@code acks}, {@code retries}, {@code delivery.timeout.ms} e {@code linger.ms} sono
 * dichiarate in {@code spring.kafka.producer.properties}.
 *
 * @author Antonio Basileo
 */
@Configuration
public class KafkaProducerConfig {

    private final KafkaProperties kafkaProperties;
    private final CustomSerializer customSerializer;

    @Value("${spring.kafka.bootstrap-servers}")
    private List<String> kafkaBootstrapServers;


    public KafkaProducerConfig(KafkaProperties kafkaProperties, CustomSerializer customSerializer) {
        this.kafkaProperties = kafkaProperties;
        this.customSerializer = customSerializer;
    }

    /**
     * Crea la factory del producer applicativo degli ordini.
     *
     * @return factory con chiave testuale e valore JSON
     */
    @Bean
    public ProducerFactory<String, OrderDTO> producerFactory() {
        return new DefaultKafkaProducerFactory<>(producerConfigs(), new StringSerializer(), customSerializer);
    }

    /**
     * Crea il template usato per l'invio degli ordini.
     *
     * @param producerFactory factory del producer applicativo
     * @return template configurato per l'invio di {@link OrderDTO}
     */
    @Bean
    public KafkaTemplate<String, OrderDTO> kafkaTemplate(ProducerFactory<String, OrderDTO> producerFactory) {
        return new KafkaTemplate<>(producerFactory);
    }

    /**
     * Crea la factory del producer per i topic di retry e DLT.
     * <p>
     * Oltre agli {@link OrderDTO} deve pubblicare i {@code byte[]} originali dei messaggi che non è
     * stato possibile deserializzare, che vanno inoltrati senza alcuna trasformazione.
     *
     * @return factory con serializzazione scelta in base al tipo del valore
     */
    @Bean
    public ProducerFactory<String, Object> retryableTopicProducerFactory() {
        Map<Class<?>, Serializer<?>> serializers = Map.of(
                byte[].class, new ByteArraySerializer(),
                OrderDTO.class, customSerializer);

        return new DefaultKafkaProducerFactory<>(
                producerConfigs(), new StringSerializer(), new DelegatingByTypeSerializer(serializers));
    }

    /**
     * Crea il template usato da Spring Kafka per ripubblicare i record falliti.
     *
     * @param retryableTopicProducerFactory factory del producer per retry e DLT
     * @return template referenziato da {@link KafkaRetryConfig}
     */
    @Bean
    public KafkaTemplate<String, Object> retryableTopicKafkaTemplate(
            ProducerFactory<String, Object> retryableTopicProducerFactory) {
        return new KafkaTemplate<>(retryableTopicProducerFactory);
    }

    // Proprietà comuni ai due producer
    private Map<String, Object> producerConfigs() {
        Map<String, Object> props = KafkaConfigBuilder.of(kafkaProperties).producer().build();

        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaBootstrapServers);

        return props;
    }
}
