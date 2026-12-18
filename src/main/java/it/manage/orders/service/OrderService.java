package it.manage.orders.service;

import it.auth.security.starter.service.AuthService;
import it.manage.orders.dto.OrderDTO;
import it.manage.orders.entity.ManageOrdersUser;
import it.manage.orders.entity.Order;
import it.manage.orders.entity.Product;
import it.manage.orders.mapper.OrderMapper;
import it.manage.orders.repository.OrderRepository;
import it.manage.orders.repository.ProductRepository;
import it.manage.orders.repository.UserRepository;
import it.manage.orders.utility.DltPayloadUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static it.manage.orders.utility.Constants.ORDER_STATUS_CREATED;

/**
 * Servizio per la gestione degli ordini.
 * <p>
 * Questa classe fornisce metodi per inviare ordini tramite Kafka.
 * </p>
 *
 * <ul>
 *   <li>Invia ordini al topic Kafka configurato.</li>
 * </ul>
 *
 * @author Antonio Basileo
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderService {

    private static final int KEY_COLUMN_LENGTH = 255;

    private final AuthService authService;
    private final OrderRepository orderRepository;
    private final OrderMapper orderMapper;
    private final ProductRepository productRepository;
    private final UserRepository userRepository;
    private final KafkaTemplate<String, OrderDTO> kafkaTemplate;

    @Value("${spring.kafka.topics}")
    private String kafkaTopic;


    /**
     * Invia un ordine al topic Kafka su una partizione specifica.
     *
     * @param order l'ordine da inviare
     */
    public void sendOrder(OrderDTO order) {
        String key = UUID.randomUUID().toString();
        order.setUsername(authService.getAuthenticatedUser().getUsername());

        ProducerRecord<String, OrderDTO> record = new ProducerRecord<>(
                kafkaTopic,
                0,
                key,
                order
        );

        kafkaTemplate.send(record);
    }

    /**
     * Salva un ordine ricevuto da Kafka, sia dal topic sia dal riprocessing della dead letter.
     * <p>
     * Ordine e scorte vengono salvati nella stessa transazione, partecipando a quella del chiamante se
     * presente. Id, stato, prezzi e IVA ricevuti vengono ignorati: viene sempre creato un nuovo ordine
     * con prezzi e IVA dei prodotti a database. L'IVA dell'ordine è valorizzata solo se tutti i prodotti
     * hanno la stessa aliquota.
     * <p>
     * Un ordine con una chiave già salvata viene ignorato, così una riconsegna non lo duplica.
     *
     * @param dto l'ordine da salvare
     * @param orderKey chiave del messaggio Kafka; senza chiave non è possibile riconoscere i duplicati
     * @throws java.util.NoSuchElementException se l'utente o un prodotto non esistono
     * @throws IllegalArgumentException se una quantità non è positiva o supera la disponibilità, o un prodotto non ha prezzo
     */
    @Transactional
    public void saveOrder(OrderDTO dto, String orderKey) {
        String idempotencyKey = toIdempotencyKey(orderKey);

        if (idempotencyKey != null && orderRepository.existsByOrderKey(idempotencyKey)) {
            log.info("Order with key '{}' already saved, skipping.", idempotencyKey);
            return;
        }

        Order order = orderMapper.toEntity(dto);
        // l'id arriva dal client: conservarlo farebbe sovrascrivere un ordine esistente
        order.setId(null);
        order.setOrderKey(idempotencyKey);
        order.setStatus(ORDER_STATUS_CREATED);
        order.setManageOrdersUser((ManageOrdersUser) userRepository.findByUsername(dto.getUsername()).orElseThrow());

        // ordine di blocco costante, per evitare deadlock fra ordini con gli stessi prodotti
        List<Product> requested = order.getProducts().stream()
                .sorted(Comparator.comparing(Product::getCode, Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();

        for (Product product : requested) {
            String productCode = product.getCode();
            Product productEntity = productRepository.findWithLockByCode(productCode).orElseThrow();
            Long discount = productEntity.getDiscount();

            if (product.getQuantity() == null || product.getQuantity() <= 0) {
                throw new IllegalArgumentException(String.format("Invalid quantity for product %s", productCode));
            }

            if (discount == 0) {
                throw new IllegalArgumentException(String.format("Product %s sold out", productCode));
            }

            if (discount < product.getQuantity()) {
                throw new IllegalArgumentException(String.format("Product %s has only %d left in stock", productCode, discount));
            }

            if (productEntity.getPrice() == null) {
                throw new IllegalArgumentException(String.format("Product %s has no price", productCode));
            }

            productEntity.setDiscount(productEntity.getDiscount() - product.getQuantity());

            // il totale è calcolato sugli elementi dell'ordine: prezzo e IVA non sono quelli del client
            product.setPrice(productEntity.getPrice());
            product.setVat(productEntity.getVat());
        }

        order.setVat(commonVat(requested));
        orderRepository.save(order);
    }

    // Stessa normalizzazione della chiave salvata in dead letter, da cui la rilegge il riprocessing
    private String toIdempotencyKey(String orderKey) {
        String key = DltPayloadUtils.truncate(DltPayloadUtils.sanitizePersistableText(orderKey), KEY_COLUMN_LENGTH);
        return key == null || key.isBlank() ? null : key;
    }

    // L'aliquota comune a tutti i prodotti, oppure null se sono diverse
    private Integer commonVat(List<Product> products) {
        List<Integer> rates = products.stream().map(Product::getVat).distinct().toList();
        return rates.size() == 1 ? rates.getFirst() : null;
    }

    /**
     * Recupera tutti gli ordini dell'utente autenticato.
     *
     * @return lista degli ordini dell'utente autenticato
     */
    public java.util.List<Order> getOrdersForAuthenticatedUser() {
        return orderRepository.findByManageOrdersUserUsername(authService.getAuthenticatedUser().getUsername());
    }
}
