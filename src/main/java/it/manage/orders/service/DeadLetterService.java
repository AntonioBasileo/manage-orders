package it.manage.orders.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.manage.orders.dto.OrderDTO;
import it.manage.orders.entity.ManageOrdersDeadLetter;
import it.manage.orders.repository.DeadLetterRepository;
import it.manage.orders.utility.DltPayloadUtils;
import it.manage.orders.utility.NonRetryableExceptions;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.NoSuchElementException;

/**
 * Riprocessing di un singolo messaggio in dead letter e registrazione del suo esito.
 * <p>
 * I due metodi usano transazioni distinte: quando l'elaborazione fallisce la sua transazione viene
 * annullata, e il conteggio dei tentativi deve comunque essere salvato.
 * <p>
 * Un errore non recuperabile ({@link NonRetryableExceptions}) esaurisce subito i tentativi. Un guasto
 * di infrastruttura invece non ne consuma, finché il record non supera l'età massima
 * {@code spring.kafka.dlt.reprocessing.infrastructure-max-age}.
 *
 * @author Antonio Basileo
 */
@Slf4j
@Service
public class DeadLetterService {

    // le colonne testuali senza definizione esplicita sono VARCHAR(255)
    private static final int ERROR_COLUMN_LENGTH = 255;

    private final ObjectMapper objectMapper;
    private final OrderService orderService;
    private final DeadLetterRepository deadLetterRepository;
    private final int maxAttempts;
    private final Duration infrastructureMaxAge;


    public DeadLetterService(ObjectMapper objectMapper,
                             OrderService orderService,
                             DeadLetterRepository deadLetterRepository,
                             @Value("${spring.kafka.dlt.reprocessing.max-attempts:5}") int maxAttempts,
                             @Value("${spring.kafka.dlt.reprocessing.infrastructure-max-age:P7D}") Duration infrastructureMaxAge) {
        this.objectMapper = objectMapper;
        this.orderService = orderService;
        this.deadLetterRepository = deadLetterRepository;
        this.maxAttempts = maxAttempts;
        this.infrastructureMaxAge = infrastructureMaxAge;
    }

    /**
     * Rielabora il messaggio e, nella stessa transazione, lo marca come processato.
     *
     * @param id id del record in dead letter
     * @throws JsonProcessingException se il payload salvato non è un ordine valido
     */
    @Transactional(rollbackFor = Exception.class)
    public void reprocess(Long id) throws JsonProcessingException {
        ManageOrdersDeadLetter deadLetter = deadLetterRepository.findById(id).orElseThrow();

        if (Boolean.TRUE.equals(deadLetter.getProcessed())) {
            return;
        }

        String payload = DltPayloadUtils.normalizeDltPayload(
                DltPayloadUtils.unescapeIfDoubleEncoded(deadLetter.getDeadLetterMessage()));

        if (payload == null) {
            throw new NoSuchElementException("deadLetterMessage");
        }

        orderService.saveOrder(objectMapper.readValue(payload, OrderDTO.class), deadLetter.getOriginalKey());

        deadLetter.setDeadLetterMessage(payload);
        deadLetter.setProcessed(true);
        deadLetter.setLastReprocessingError(null);
    }

    /**
     * Registra un tentativo di riprocessing fallito.
     *
     * @param id id del record in dead letter
     * @param cause errore che ha fatto fallire il tentativo
     */
    @Transactional
    public void registerFailure(Long id, Exception cause) {
        ManageOrdersDeadLetter deadLetter = deadLetterRepository.findById(id).orElseThrow();
        int retryCount = nextRetryCount(deadLetter, cause);

        deadLetter.setRetryCount(retryCount);
        deadLetter.setLastReprocessingError(DltPayloadUtils.truncate(
                DltPayloadUtils.sanitizePersistableText(cause.getMessage()), ERROR_COLUMN_LENGTH));
        deadLetter.setExceptionClass(cause.getClass().getName());

        log.warn("DLT record id={}: tentativi consumati {}/{}", id, retryCount, maxAttempts);
    }

    // Calcola il nuovo contatore dei tentativi in base al tipo di errore
    private int nextRetryCount(ManageOrdersDeadLetter deadLetter, Exception cause) {
        if (NonRetryableExceptions.matches(cause)) {
            return maxAttempts;
        }

        boolean withinMaxAge = deadLetter.getCreatedAt() != null
                && LocalDateTime.now().isBefore(deadLetter.getCreatedAt().plus(infrastructureMaxAge));

        return withinMaxAge && NonRetryableExceptions.isInfrastructureFailure(cause)
                ? deadLetter.getRetryCount()
                : deadLetter.getRetryCount() + 1;
    }
}
