package it.manage.orders.consumer;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.manage.orders.dto.OrderDTO;
import it.manage.orders.entity.ManageOrdersDeadLetter;
import it.manage.orders.repository.DeadLetterRepository;
import it.manage.orders.service.OrderService;
import it.manage.orders.utility.DltPayloadUtils;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.DltHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Optional;


/**
 * Consumer Kafka per la ricezione e la gestione degli ordini.
 * <p>
 * Questa classe intercetta i messaggi provenienti dal topic Kafka configurato,
 * elabora l'ordine JSON ricevuto e gestisce i messaggi finiti in dead letter.
 * </p>
 *
 * @author Antonio Basileo
 */
@Service(CustomKafkaListener.BEAN_NAME)
@Slf4j
public class CustomKafkaListener {

    public static final String BEAN_NAME = "customKafkaListener";
    public static final String LISTENER_ID = "manage-orders-listener";
    public static final String DLT_HANDLER_METHOD = "handleDltMessage";

    private final ObjectMapper objectMapper;
    private final OrderService orderService;
    private final DeadLetterRepository deadLetterRepository;
    private final int maxAttempts;

    // breve, perché moltiplicata per i record di un poll deve restare entro max.poll.interval.ms
    @Value("${spring.kafka.dlt.save-failure-backoff-ms:2000}")
    private long saveFailureBackoffMs;

    // le colonne testuali senza definizione esplicita sono VARCHAR(255)
    private static final int TEXT_COLUMN_LENGTH = 255;


    public CustomKafkaListener(ObjectMapper objectMapper,
                               OrderService orderService,
                               DeadLetterRepository deadLetterRepository,
                               @Value("${spring.kafka.dlt.reprocessing.max-attempts:5}") int maxAttempts) {
        this.objectMapper = objectMapper;
        this.orderService = orderService;
        this.deadLetterRepository = deadLetterRepository;
        this.maxAttempts = maxAttempts;
    }


    @KafkaListener(
        id = LISTENER_ID,
        idIsGroup = false,
        topics = "${spring.kafka.topics}",
        containerFactory = "manageOrdersListenerContainerFactory")
    public void consume(ConsumerRecord<String, OrderDTO> consumerRecord) {
        log.debug("consume({})", consumerRecord);
        log.debug("KEY:{}\tVALUE:{}", consumerRecord.key(), consumerRecord.value());

        Optional<OrderDTO> value = Optional.ofNullable(consumerRecord.value());

        if (value.isEmpty()) {
            log.warn("Received tombstone for key: '{}'", consumerRecord.key());
            return;
        }

        log.info("Processing order: {}", value.get());
        orderService.saveOrder(value.get(), consumerRecord.key());
        log.info("Order processed successfully.");
    }

    @DltHandler
    public void handleDltMessage(
        ConsumerRecord<?, ?> consumerRecord,
        @Header(KafkaHeaders.RECEIVED_TOPIC) String receivedTopic,
        @Header(value = KafkaHeaders.ORIGINAL_TOPIC, required = false) String originalTopic,
        @Header(value = KafkaHeaders.ORIGINAL_PARTITION, required = false) Integer originalPartition,
        @Header(value = KafkaHeaders.ORIGINAL_OFFSET, required = false) Long originalOffset,
        @Header(value = KafkaHeaders.EXCEPTION_CAUSE_FQCN, required = false) String exceptionClass,
        @Header(value = KafkaHeaders.EXCEPTION_STACKTRACE, required = false) String exceptionMessage) {
        log.info("Message received on Dead Letter Topic. Info: receivedTopic='{}', key='{}', originalTopic='{}', originalPartition='{}', originalOffset='{}', exceptionClass='{}', exceptionMessage='{}'",
            receivedTopic,
            consumerRecord.key(),
            originalTopic,
            originalPartition,
            originalOffset,
            exceptionClass,
            exceptionMessage);

        String payload = DltPayloadUtils.normalizeDltPayload(payloadToString(consumerRecord.value()));
        boolean readable = isReadable(payload);

        // il messaggio non va mai perso: se illeggibile si conservano i byte originali
        if (!readable && consumerRecord.value() instanceof byte[] bytes) {
            payload = DltPayloadUtils.toBase64(bytes);
        }

        save(
            ManageOrdersDeadLetter.builder()
                .originalKey(DltPayloadUtils.truncate(
                    DltPayloadUtils.sanitizePersistableText(payloadToString(consumerRecord.key())), TEXT_COLUMN_LENGTH))
                .deadLetterMessage(payload)
                .receivedTopic(receivedTopic)
                .originalTopic(originalTopic)
                .originalPartition(originalPartition)
                .originalOffset(originalOffset)
                .exceptionClass(DltPayloadUtils.truncate(exceptionClass, TEXT_COLUMN_LENGTH))
                .exceptionMessage(DltPayloadUtils.sanitizePersistableText(exceptionMessage))
                // un payload non rileggibile esce subito dal perimetro del riprocessing
                .retryCount(readable ? 0 : maxAttempts)
                .processed(false)
                .build());

        log.info("Dead letter message successfully saved on DB.");
    }

    // Se il salvataggio fallisce il record torna subito sulla DLT: l'attesa evita che giri a vuoto
    private void save(ManageOrdersDeadLetter deadLetter) {
        try {
            deadLetterRepository.save(deadLetter);
        } catch (RuntimeException e) {
            log.error("Unable to save the dead letter message, next attempt in {} ms.", saveFailureBackoffMs, e);
            pause();
            throw e;
        }
    }

    private void pause() {
        try {
            Thread.sleep(saveFailureBackoffMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // Riconduce a testo la chiave o il valore grezzo di un record
    private String payloadToString(Object payload) {
        return switch (payload) {
            case null -> null;
            case byte[] bytes -> new String(bytes, StandardCharsets.UTF_8);
            default -> payload.toString();
        };
    }

    // Indica se il riprocessing sarà in grado di rileggere il payload
    private boolean isReadable(String payload) {
        if (payload == null) {
            return false;
        }

        try {
            return objectMapper.readValue(payload, OrderDTO.class) != null;
        } catch (JacksonException e) {
            log.warn("Unreadable DLT payload: {}", e.getOriginalMessage());
            return false;
        }
    }
}
