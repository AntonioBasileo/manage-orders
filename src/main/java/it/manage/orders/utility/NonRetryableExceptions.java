package it.manage.orders.utility;

import com.fasterxml.jackson.core.exc.StreamReadException;
import com.fasterxml.jackson.databind.DatabindException;
import org.apache.kafka.common.errors.RetriableException;
import org.apache.kafka.common.errors.SerializationException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.kafka.support.serializer.DeserializationException;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.transaction.CannotCreateTransactionException;

import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.time.DateTimeException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;

/**
 * Eccezioni per le quali un nuovo tentativo non può cambiare l'esito.
 * <p>
 * Sono errori deterministici: payload malformato, utente o prodotto inesistente. La lista è usata sia
 * da {@code KafkaRetryConfig}, per mandare il record direttamente in DLT, sia dal riprocessing dei
 * messaggi in dead letter, per esaurire subito i tentativi. In entrambi i casi viene considerata
 * l'intera catena delle cause.
 *
 * @author Antonio Basileo
 */
public final class NonRetryableExceptions {

    /** Classi di eccezione considerate non recuperabili. */
    public static final List<Class<? extends Throwable>> CLASSES = List.of(
            NoSuchElementException.class,
            NumberFormatException.class,
            DateTimeException.class,
            DeserializationException.class,
            SerializationException.class,
            MessageConversionException.class,
            ClassCastException.class,
            StreamReadException.class,
            DatabindException.class);

    /** Errori di database o di rete: non dipendono dal messaggio. */
    private static final List<Class<? extends Throwable>> INFRASTRUCTURE_ERRORS = List.of(
            TransientDataAccessException.class,
            DataAccessResourceFailureException.class,
            CannotCreateTransactionException.class,
            SocketException.class,
            SocketTimeoutException.class,
            UnknownHostException.class,
            RetriableException.class);


    private NonRetryableExceptions() {
    }

    /**
     * Indica se un ulteriore tentativo è inutile. Un errore di infrastruttura nella catena delle cause
     * prevale: il messaggio è integro anche se l'errore arriva incapsulato in una classe non ritentabile.
     *
     * @param exception eccezione da classificare
     * @return {@code true} se l'eccezione, o una sua causa, è non recuperabile
     */
    public static boolean matches(Throwable exception) {
        return !isInfrastructureFailure(exception) && causeChain(exception).stream()
                .anyMatch(current -> CLASSES.stream().anyMatch(type -> type.isInstance(current)));
    }

    /**
     * Indica se l'errore dipende dall'infrastruttura e non dal contenuto del messaggio.
     *
     * @param exception eccezione da classificare
     * @return {@code true} se un nuovo tentativo può riuscire senza modificare il messaggio
     */
    public static boolean isInfrastructureFailure(Throwable exception) {
        return causeChain(exception).stream()
                .anyMatch(current -> INFRASTRUCTURE_ERRORS.stream().anyMatch(type -> type.isInstance(current)));
    }

    // Elenca l'eccezione e le sue cause; le eccezioni già visitate interrompono le catene cicliche
    private static List<Throwable> causeChain(Throwable exception) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Throwable> chain = new ArrayList<>();

        for (var current = exception; current != null && visited.add(current); current = current.getCause()) {
            chain.add(current);
        }

        return chain;
    }
}
