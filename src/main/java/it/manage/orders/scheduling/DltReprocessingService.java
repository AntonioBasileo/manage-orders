package it.manage.orders.scheduling;

import it.manage.orders.entity.ManageOrdersDeadLetter;
import it.manage.orders.repository.DeadLetterRepository;
import it.manage.orders.service.DeadLetterService;
import it.manage.orders.utility.DltPayloadUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Servizio applicativo che riprocessa periodicamente i messaggi finiti in dead letter e salvati su database.
 * <p>
 * Il servizio lavora sui record della tabella {@code manage_orders_dead_letter},
 * popolata dal DLT handler del consumer principale.
 * <p>
 * La selezione dei record da trattare avviene secondo questi criteri:
 * <ul>
 *   <li>Il record non deve risultare ancora processato ({@code processed = false});</li>
 *   <li>Il numero di tentativi di riprocessamento deve essere inferiore al limite configurato;</li>
 *   <li>Il numero massimo di record per singola esecuzione è limitato da property.</li>
 * </ul>
 * <p>
 * Il job è schedulato a intervallo fisso e non è transazionale: ogni record viene elaborato in una
 * transazione indipendente, così il fallimento di uno non annulla l'esito degli altri.
 * <p>
 * Proprietà configurabili principali:
 * <ul>
 *   <li>{@code spring.kafka.dlt.reprocessing.interval-ms}: intervallo tra due esecuzioni del job;</li>
 *   <li>{@code spring.kafka.dlt.reprocessing.max-per-run}: numero massimo di record trattati per esecuzione;</li>
 *   <li>{@code spring.kafka.dlt.reprocessing.max-attempts}: numero massimo di tentativi di riprocessamento per record.</li>
 * </ul>
 *
 * @author Antonio Basileo
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DltReprocessingService {

    private final DeadLetterRepository deadLetterRepository;
    private final DeadLetterService deadLetterService;

    @Value("${spring.kafka.dlt.reprocessing.max-per-run:100}")
    private int maxPerRun;

    @Value("${spring.kafka.dlt.reprocessing.max-attempts:5}")
    private int maxAttempts;


    /**
     * Esegue il riprocessamento periodico dei record DLT ancora pendenti.
     * <p>
     * Il metodo viene invocato automaticamente dallo scheduler Spring con due tempi distinti:
     * <ul>
     *   <li>La prima esecuzione parte dopo {@code spring.kafka.dlt.reprocessing.initial-delay-ms};</li>
     *   <li>Le esecuzioni successive usano {@code fixedDelay} ({@code spring.kafka.dlt.reprocessing.interval-ms})</li>
     * </ul>
     * A ogni run:
     * <ol>
     *   <li>Estrae dal database un batch di record non processati con {@code retryCount < maxAttempts};</li>
     *   <li>Affida ciascun record a {@link DeadLetterService#reprocess}, in una transazione propria;</li>
     *   <li>In caso di errore registra l'esito con {@link DeadLetterService#registerFailure}.</li>
     * </ol>
     */
    @Scheduled(fixedDelayString = "${spring.kafka.dlt.reprocessing.interval-ms:600000}",
            initialDelayString = "${spring.kafka.dlt.reprocessing.initial-delay-ms:300000}")
    public void reprocessPendingMessages() {
        log.info("DLT reprocessing: inizio esecuzione.");
        List<ManageOrdersDeadLetter> pending = deadLetterRepository
                .findByProcessedFalseAndRetryCountLessThan(maxAttempts, PageRequest.of(0, maxPerRun));

        if (pending.isEmpty()) {
            log.info("DLT reprocessing: nessun messaggio da processare.");
            return;
        }

        log.info("DLT reprocessing: trovati {} messaggi da riprocessare.", pending.size());

        pending.forEach(dl -> reprocess(dl.getId()));
    }

    // Un record che fallisce, anche nella registrazione dell'esito, non deve interrompere i successivi
    private void reprocess(Long id) {
        try {
            deadLetterService.reprocess(id);
            log.info("DLT record id={} riprocessato con successo.", id);
        } catch (Exception e) {
            log.error("DLT record id={} fallito: {}", id, DltPayloadUtils.sanitizePersistableText(e.getMessage()));
            registerFailure(id, e);
        }
    }

    // La transazione del tentativo è già annullata: l'esito viene scritto in una nuova
    private void registerFailure(Long id, Exception cause) {
        try {
            deadLetterService.registerFailure(id, cause);
        } catch (Exception e) {
            log.error("DLT record id={}: impossibile registrare l'esito del tentativo.", id, e);
        }
    }
}
