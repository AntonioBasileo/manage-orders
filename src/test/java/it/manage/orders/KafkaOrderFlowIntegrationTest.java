package it.manage.orders;

import it.manage.orders.dto.OrderDTO;
import it.manage.orders.dto.ProductDTO;
import it.manage.orders.entity.ManageOrdersDeadLetter;
import it.manage.orders.entity.ManageOrdersUser;
import it.manage.orders.entity.Product;
import it.manage.orders.health.KafkaListenerContainerHealthIndicator;
import it.manage.orders.repository.DeadLetterRepository;
import it.manage.orders.repository.OrderRepository;
import it.manage.orders.repository.ProductRepository;
import it.manage.orders.repository.UserRepository;
import it.manage.orders.scheduling.DltReprocessingService;
import it.manage.orders.service.DeadLetterService;
import it.manage.orders.service.OrderService;
import it.manage.orders.utility.DltPayloadUtils;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Duration;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDateTime;
import java.util.concurrent.CyclicBarrier;
import java.util.regex.Pattern;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Flusso completo dell'applicazione con broker Kafka embedded e database in memoria: consumo, retry su
 * topic, DLT, salvataggio su database e riprocessing, con transazioni reali.
 * <p>
 * Ogni test usa utente, prodotti e chiave propri, così non dipende dall'ordine di esecuzione.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
        "spring.kafka.retry.max-attempts=3",
        "spring.kafka.retry.initial-interval-ms=100",
        "spring.kafka.retry.max-interval-ms=1000",
        // il job viene invocato dai test, non dallo scheduler
        "spring.kafka.dlt.reprocessing.initial-delay-ms=3600000",
        "spring.datasource.url=jdbc:h2:mem:orders;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=20000;MODE=MySQL",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.default_schema=PUBLIC",
        // tabelle create dal changelog di produzione; Hibernate controlla solo che corrispondano alle entità
        "spring.jpa.properties.hibernate.hbm2ddl.auto=validate",
        "manage-orders.db.schema=PUBLIC",
        // il broker embedded non ha TLS né SASL
        "KAFKA_SECURITY_PROTOCOL=PLAINTEXT",
        // chiave fittizia, valida solo per questo contesto di test
        "jwt.secret=dGVzdC1vbmx5LWp3dC1zaWduaW5nLWtleS1ub3QtYS1yZWFsLXNlY3JldC0wMTIzNDU2Nzg5"
})
@EmbeddedKafka(partitions = 1, topics = "topic-orders")
@ExtendWith(OutputCaptureExtension.class)
class KafkaOrderFlowIntegrationTest {

    private static final String TOPIC = "topic-orders";
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Autowired
    private EmbeddedKafkaBroker broker;
    @Autowired
    private KafkaTemplate<String, OrderDTO> kafkaTemplate;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private ProductRepository productRepository;
    @Autowired
    private DltReprocessingService dltReprocessingService;
    @Autowired
    private DeadLetterService deadLetterService;
    @Autowired
    private KafkaListenerContainerHealthIndicator healthIndicator;

    @LocalServerPort
    private int port;
    @Autowired
    private TransactionTemplate transactionTemplate;

    @MockitoSpyBean
    private PasswordEncoder passwordEncoder;
    @MockitoSpyBean
    private OrderService orderService;
    @MockitoSpyBean
    private OrderRepository orderRepository;
    @MockitoSpyBean
    private DeadLetterRepository deadLetterRepository;

    @Test
    void shouldStartWithEveryListenerContainerRunning() {
        await().atMost(TIMEOUT).untilAsserted(() ->
                assertThat(healthIndicator.health().getStatus()).isEqualTo(Status.UP));
    }

    @Test
    void shouldPersistAnOrderPublishedOnTheTopic() {
        String username = newUser();
        String code = newProduct(10L);

        kafkaTemplate.send(TOPIC, id(), order(username, code, 1L));

        await().atMost(TIMEOUT).untilAsserted(() ->
                assertThat(orderRepository.findByManageOrdersUserUsername(username)).hasSize(1));
        assertThat(stock(code)).isEqualTo(9L);
    }

    @Test
    void shouldNotTouchTheStockWhenTheSecondProductOfATopicOrderFails() {
        String username = newUser();
        // i prodotti sono elaborati in ordine di codice: il primo viene scalato prima che il secondo fallisca
        String available = newProduct("A-" + id(), 10L);
        String soldOut = newProduct("B-" + id(), 0L);
        String key = id();
        var order = order(username, available, 4L);
        order.setProducts(Set.of(productLine(available, 4L), productLine(soldOut, 1L)));

        kafkaTemplate.send(TOPIC, key, order);

        awaitDeadLetter(key);
        assertThat(stock(available)).isEqualTo(10L);
        assertThat(orderRepository.findByManageOrdersUserUsername(username)).isEmpty();
    }

    @Test
    void shouldNotLetAClientIdTakeOverAnotherUsersOrder() {
        String victim = newUser();
        String attacker = newUser();
        orderService.saveOrder(order(victim, newProduct(10L), 1L), id());
        Long victimOrderId = orderRepository.findByManageOrdersUserUsername(victim).getFirst().getId();

        var forged = order(attacker, "unused", 1L);
        forged.setId(victimOrderId);
        forged.setProducts(Set.of());
        orderService.saveOrder(forged, id());

        assertThat(orderRepository.findByManageOrdersUserUsername(victim))
                .singleElement()
                .satisfies(saved -> assertThat(saved.getId()).isEqualTo(victimOrderId));
        assertThat(orderRepository.findByManageOrdersUserUsername(attacker))
                .singleElement()
                .satisfies(saved -> assertThat(saved.getId()).isNotEqualTo(victimOrderId));
    }

    @Test
    void shouldNotLoseAStockUpdateWithConcurrentOrders() throws Exception {
        String first = newUser();
        String second = newUser();
        String code = newProduct(10L);
        var firstHoldsTheLock = new CountDownLatch(1);
        var releaseFirst = new CountDownLatch(1);
        // il primo ordine si ferma a transazione aperta, dopo aver letto il prodotto
        doAnswer(invocation -> {
            firstHoldsTheLock.countDown();
            assertThat(releaseFirst.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();
            return mockingDetails(orderRepository).getMockCreationSettings().getDefaultAnswer().answer(invocation);
        }).when(orderRepository).save(argThat(o -> o != null && o.getManageOrdersUser() != null
                && first.equals(o.getManageOrdersUser().getUsername())));

        try (var executor = Executors.newFixedThreadPool(2)) {
            var firstOrder = executor.submit(() -> orderService.saveOrder(order(first, code, 6L), id()));
            assertThat(firstHoldsTheLock.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();
            var secondOrder = executor.submit(() -> orderService.saveOrder(order(second, code, 6L), id()));

            try {
                // il secondo deve restare in attesa del blocco sul prodotto
                assertThatThrownBy(() -> secondOrder.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
            } finally {
                releaseFirst.countDown();
            }

            firstOrder.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            assertThatThrownBy(() -> secondOrder.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS))
                    .hasRootCauseInstanceOf(IllegalArgumentException.class)
                    .hasRootCauseMessage("Product " + code + " has only 4 left in stock");
        }

        assertThat(stock(code)).isEqualTo(4L);
    }

    @Test
    void shouldReprocessAnOrderWithQuotesInItsValues() throws Exception {
        String username = newUser();
        String code = newProduct(10L);
        var deadLetter = deadLetterRepository.save(ManageOrdersDeadLetter.builder()
                .receivedTopic(TOPIC + "-dlt")
                .deadLetterMessage("{\"username\":\"" + username + "\",\"status\":\"a \\\"b\\\" c\","
                        + "\"products\":[{\"code\":\"" + code + "\",\"quantity\":1,\"price\":1}]}")
                .processed(false)
                // escluso dal job invocato da altri test
                .retryCount(5)
                .build());

        deadLetterService.reprocess(deadLetter.getId());

        assertThat(orderRepository.findByManageOrdersUserUsername(username))
                .singleElement()
                // lo stato del payload è ignorato: lo assegna il server
                .satisfies(saved -> assertThat(saved.getStatus()).isEqualTo("CREATED"));
        // il payload riprocessato conserva le virgolette nei valori
        assertThat(deadLetterRepository.findById(deadLetter.getId()).orElseThrow().getDeadLetterMessage())
                .isEqualTo(deadLetter.getDeadLetterMessage());
    }

    @Test
    void shouldStoreADeadLetterWithAKeyLongerThanItsColumn() {
        String key = id() + "k".repeat(300);
        String storedKey = key.substring(0, 255);

        sendRaw(key, "broken".getBytes(UTF_8));

        awaitDeadLetter(storedKey);
    }

    @Test
    void shouldSendAnUnreadableMessageStraightToTheDeadLetterTable() {
        String key = id();
        byte[] payload = {'n', 'o', 0, -1};

        sendRaw(key, payload);

        var deadLetter = awaitDeadLetter(key);
        assertThat(deadLetter.getDeadLetterMessage()).isEqualTo(DltPayloadUtils.toBase64(payload));
        assertThat(deadLetter.getRetryCount()).isEqualTo(5);
        assertThat(deadLetter.getOriginalTopic()).isEqualTo(TOPIC);
        assertThat(deadLetter.getReceivedTopic()).isEqualTo(TOPIC + "-dlt");
        assertThat(deadLetter.getExceptionClass()).isEqualTo("org.springframework.kafka.support.serializer.DeserializationException");
    }

    @Test
    void shouldNotRetryAnOrderForAMissingProduct() {
        String username = newUser();
        String key = id();

        kafkaTemplate.send(TOPIC, key, order(username, "missing-" + key, 1L));

        var deadLetter = awaitDeadLetter(key);
        assertThat(deadLetter.getRetryCount()).isZero();
        assertThat(deadLetter.getExceptionClass()).isEqualTo("java.util.NoSuchElementException");
        verify(orderService, times(1)).saveOrder(argThat(dto -> dto != null && username.equals(dto.getUsername())), eq(key));
    }

    @Test
    void shouldRetryASoldOutOrderThenReprocessItFromTheDeadLetterTable() {
        String username = newUser();
        String code = newProduct(0L);
        String key = id();

        kafkaTemplate.send(TOPIC, key, order(username, code, 2L));

        var deadLetter = awaitDeadLetter(key);
        assertThat(deadLetter.getRetryCount()).isZero();
        verify(orderService, times(3)).saveOrder(argThat(dto -> dto != null && username.equals(dto.getUsername())), eq(key));

        setStock(code, 5L);
        dltReprocessingService.reprocessPendingMessages();

        assertThat(deadLetterRepository.findById(deadLetter.getId()).orElseThrow().getProcessed()).isTrue();
        assertThat(orderRepository.findByManageOrdersUserUsername(username)).hasSize(1);
        assertThat(stock(code)).isEqualTo(3L);
    }

    @Test
    void shouldRollBackTheStockWhenTheReprocessingFails() {
        String username = newUser();
        String code = newProduct(10L);
        var deadLetter = deadLetterRepository.save(ManageOrdersDeadLetter.builder()
                .receivedTopic(TOPIC + "-dlt")
                .deadLetterMessage("{\"username\":\"" + username + "\",\"products\":[{\"code\":\"" + code
                        + "\",\"quantity\":4,\"price\":1}]}")
                .processed(false)
                // escluso dal job invocato da altri test
                .retryCount(5)
                .build());
        doThrow(new DataIntegrityViolationException("boom"))
                .when(orderRepository).save(argThat(o -> o != null && o.getManageOrdersUser() != null
                        && username.equals(o.getManageOrdersUser().getUsername())));

        assertThatThrownBy(() -> deadLetterService.reprocess(deadLetter.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(stock(code)).isEqualTo(10L);
        assertThat(deadLetterRepository.findById(deadLetter.getId()).orElseThrow().getProcessed()).isFalse();
    }

    @Test
    void shouldSkipTombstones() {
        String username = newUser();
        String code = newProduct(10L);
        String key = id();

        sendRaw(key, null);
        kafkaTemplate.send(TOPIC, key, order(username, code, 1L));

        await().atMost(TIMEOUT).untilAsserted(() ->
                assertThat(orderRepository.findByManageOrdersUserUsername(username)).hasSize(1));
        assertThat(deadLettersWithKey(key)).isEmpty();
    }

    @Test
    void shouldNotLoseTheMessageWhenTheDeadLetterCannotBeSavedAtFirst() {
        String key = id();
        doThrow(new DataAccessResourceFailureException("db down"))
                // lo spy di un repository non ha un "metodo reale": si delega con la risposta di default
                .doAnswer(invocation -> mockingDetails(deadLetterRepository)
                        .getMockCreationSettings().getDefaultAnswer().answer(invocation))
                .when(deadLetterRepository).save(argThat(d -> d != null && key.equals(d.getOriginalKey())));

        sendRaw(key, "broken".getBytes(UTF_8));

        assertThat(awaitDeadLetter(key).getDeadLetterMessage())
                .isEqualTo(DltPayloadUtils.toBase64("broken".getBytes(UTF_8)));
    }

    @Test
    void shouldRegisterAPlainUserWhateverRoleIsRequested() throws Exception {
        String username = "api-" + id();

        assertThat(register(username, "secret", "ROLE_ADMIN").statusCode()).isEqualTo(200);

        transactionTemplate.executeWithoutResult(status -> assertThat(userRepository.findById(username).orElseThrow())
                .isInstanceOf(ManageOrdersUser.class)
                .satisfies(user -> assertThat(user.getRoles()).containsExactly("ROLE_USER")));
        var response = call("POST", "/api/products/add-product",
                "{\"code\":\"X-" + id() + "\",\"price\":1,\"discount\":1}", login(username, "secret"));
        assertThat(response.statusCode()).isEqualTo(403);
    }

    @Test
    void shouldNotOverwriteAnExistingAccount() throws Exception {
        String username = "api-" + id();
        register(username, "first", null);

        assertThat(register(username, "second", null).statusCode()).isEqualTo(409);

        assertThat(login(username, "first")).isNotNull();
        assertThat(login(username, "second")).isNull();
    }

    @Test
    void shouldCreateOnlyOneAccountWithConcurrentRegistrations() throws Exception {
        String username = "api-" + id();
        // entrambe le richieste superano il controllo di esistenza prima che una delle due scriva
        var bothChecked = new CyclicBarrier(2);
        doAnswer(invocation -> {
            bothChecked.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            return invocation.callRealMethod();
        }).when(passwordEncoder).encode("race");

        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> register(username, "race", null).statusCode());
            var second = executor.submit(() -> register(username, "race", null).statusCode());

            assertThat(List.of(first.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS),
                    second.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS))).containsExactlyInAnyOrder(200, 409);
        }
    }

    @Test
    void shouldAnswerBadRequestToATooLongPasswordWithoutLoggingIt(CapturedOutput output) throws Exception {
        String username = "api-" + id();
        String password = "s3gret\u00e8".repeat(10);

        var response = register(username, password, null);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).doesNotContain("s3gret");
        assertThat(userRepository.existsById(username)).isFalse();
        assertThat(output.getAll()).doesNotContain("s3gret");
    }

    @Test
    void shouldAcceptA72BytePasswordAndRefuseALongerOneAtLogin() throws Exception {
        String username = "api-" + id();
        String password = "\u00e8".repeat(36);

        assertThat(register(username, password, null).statusCode()).isEqualTo(200);

        assertThat(login(username, password)).isNotNull();
        var wrong = call("GET", "/auth/login",
                "{\"username\":\"" + username + "\",\"password\":\"" + "x".repeat(100) + "\"}", null);
        assertThat(wrong.statusCode()).isBetween(400, 499);
    }

    @Test
    void shouldLetARegisteredUserOrderAtTheServerPrice() throws Exception {
        String username = "api-" + id();
        register(username, "secret", null);
        String code = newProduct("P-" + id(), 10L, "12.50", 22);
        String forged = "{\"id\":999999,\"username\":\"someone-else\",\"status\":\"PAID\",\"vat\":1,"
                + "\"totalAmount\":0.01,\"creationDate\":\"2000-01-01T00:00:00\","
                + "\"products\":[{\"code\":\"" + code + "\",\"quantity\":2,\"price\":0.01,\"vat\":1}]}";

        var response = call("POST", "/api/orders/send-order", forged, login(username, "secret"));

        assertThat(response.statusCode()).isEqualTo(200);
        await().atMost(TIMEOUT).untilAsserted(() ->
                assertThat(orderRepository.findByManageOrdersUserUsername(username)).hasSize(1));
        var saved = orderRepository.findByManageOrdersUserUsername(username).getFirst();
        assertThat(saved.getTotalAmount()).isEqualByComparingTo("25.00");
        assertThat(saved.getVat()).isEqualTo(22);
        assertThat(saved.getStatus()).isEqualTo("CREATED");
        assertThat(saved.getCreationDate()).isAfter(LocalDateTime.now().minusMinutes(5));
        assertThat(saved.getId()).isNotEqualTo(999999L);
        assertThat(productRepository.findByCode(code).orElseThrow().getPrice()).isEqualByComparingTo("12.50");
    }

    @Test
    void shouldLeaveTheOrderVatEmptyWithMixedRates() {
        String username = newUser();
        String reduced = newProduct("P-" + id(), 5L, "10.00", 10);
        String ordinary = newProduct("P-" + id(), 5L, "20.00", 22);
        var order = order(username, reduced, 1L);
        order.setProducts(Set.of(productLine(reduced, 1L), productLine(ordinary, 2L)));

        orderService.saveOrder(order, id());

        var saved = orderRepository.findByManageOrdersUserUsername(username).getFirst();
        assertThat(saved.getVat()).isNull();
        assertThat(saved.getTotalAmount()).isEqualByComparingTo("50.00");
    }

    @Test
    void shouldRejectAProductWithoutPrice() {
        String username = newUser();
        String code = newProduct("P-" + id(), 5L, null, 22);

        assertThatThrownBy(() -> orderService.saveOrder(order(username, code, 1L), id()))
                .hasMessage("Product " + code + " has no price");

        assertThat(stock(code)).isEqualTo(5L);
        assertThat(orderRepository.findByManageOrdersUserUsername(username)).isEmpty();
    }

    @Test
    void shouldSaveARedeliveredMessageOnlyOnce() {
        String username = newUser();
        String code = newProduct(10L);
        String key = id();

        kafkaTemplate.send(TOPIC, key, order(username, code, 2L));
        kafkaTemplate.send(TOPIC, key, order(username, code, 2L));
        // stessa partizione: quando il terzo è salvato i primi due sono già stati elaborati
        kafkaTemplate.send(TOPIC, id(), order(username, code, 1L));

        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(stock(code)).isEqualTo(7L));
        assertThat(orderRepository.findByManageOrdersUserUsername(username)).hasSize(2);
        // il duplicato è scartato prima di arrivare al database, senza passare da retry e DLT
        verify(orderRepository, times(1)).save(argThat(o -> o != null && key.equals(o.getOrderKey())));
        assertThat(deadLettersWithKey(key)).isEmpty();
    }

    @Test
    void shouldNotDuplicateAnAlreadySavedOrderWhenReprocessingTheDeadLetter() throws Exception {
        String username = newUser();
        String code = newProduct(10L);
        String key = id();
        orderService.saveOrder(order(username, code, 4L), key);
        var deadLetter = deadLetterRepository.save(ManageOrdersDeadLetter.builder()
                .receivedTopic(TOPIC + "-dlt")
                .originalKey(key)
                .deadLetterMessage("{\"username\":\"" + username + "\",\"products\":[{\"code\":\"" + code
                        + "\",\"quantity\":4}]}")
                .processed(false)
                .retryCount(5)
                .build());

        deadLetterService.reprocess(deadLetter.getId());

        assertThat(deadLetterRepository.findById(deadLetter.getId()).orElseThrow().getProcessed()).isTrue();
        assertThat(orderRepository.findByManageOrdersUserUsername(username)).hasSize(1);
        assertThat(stock(code)).isEqualTo(6L);
    }

    @Test
    void shouldNotRecogniseDuplicatesWithoutAKey() {
        String username = newUser();
        String code = newProduct(10L);

        orderService.saveOrder(order(username, code, 1L), null);
        orderService.saveOrder(order(username, code, 1L), " ");
        orderService.saveOrder(order(username, code, 1L), null);

        assertThat(orderRepository.findByManageOrdersUserUsername(username)).hasSize(3);
    }

    @Test
    void shouldRollBackTheSecondOfTwoConcurrentDeliveriesOfTheSameKey() throws Exception {
        String username = newUser();
        String code = newProduct(10L);
        String key = id();
        var firstHoldsTheLock = new CountDownLatch(1);
        var releaseFirst = new CountDownLatch(1);
        doAnswer(invocation -> {
            firstHoldsTheLock.countDown();
            assertThat(releaseFirst.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();
            return mockingDetails(orderRepository).getMockCreationSettings().getDefaultAnswer().answer(invocation);
        }).doAnswer(invocation -> mockingDetails(orderRepository).getMockCreationSettings().getDefaultAnswer()
                .answer(invocation))
                .when(orderRepository).save(argThat(o -> o != null && key.equals(o.getOrderKey())));

        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> orderService.saveOrder(order(username, code, 2L), key));
            assertThat(firstHoldsTheLock.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();
            var second = executor.submit(() -> orderService.saveOrder(order(username, code, 2L), key));
            try {
                assertThatThrownBy(() -> second.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
            } finally {
                releaseFirst.countDown();
            }

            first.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            assertThatThrownBy(() -> second.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS))
                    .hasCauseInstanceOf(DataIntegrityViolationException.class);
        }

        assertThat(orderRepository.findByManageOrdersUserUsername(username)).hasSize(1);
        assertThat(stock(code)).isEqualTo(8L);
    }

    private HttpResponse<String> register(String username, String password, String role) throws Exception {
        String roleField = role == null ? "" : ",\"role\":\"" + role + "\"";
        return call("POST", "/auth/register-user",
                "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"" + roleField + "}", null);
    }

    // restituisce il token, oppure null se l'accesso è rifiutato
    private String login(String username, String password) throws Exception {
        var response = call("GET", "/auth/login",
                "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}", null);
        var matcher = Pattern.compile("\"token\"\\s*:\\s*\"([^\"]+)\"").matcher(response.body());
        return response.statusCode() == 200 && matcher.find() ? matcher.group(1) : null;
    }

    private HttpResponse<String> call(String method, String path, String body, String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/manage-orders" + path))
                .header("Content-Type", "application/json")
                .timeout(TIMEOUT)
                .method(method, HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private ManageOrdersDeadLetter awaitDeadLetter(String key) {
        await().atMost(TIMEOUT).untilAsserted(() -> assertThat(deadLettersWithKey(key)).hasSize(1));
        return deadLettersWithKey(key).getFirst();
    }

    private List<ManageOrdersDeadLetter> deadLettersWithKey(String key) {
        return deadLetterRepository.findAll().stream()
                .filter(deadLetter -> key.equals(deadLetter.getOriginalKey()))
                .toList();
    }

    private void sendRaw(String key, byte[] value) {
        var factory = new DefaultKafkaProducerFactory<>(
                Map.<String, Object>of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, broker.getBrokersAsString()),
                new StringSerializer(), new ByteArraySerializer());
        try {
            new KafkaTemplate<>(factory).send(TOPIC, key, value).join();
        } finally {
            factory.destroy();
        }
    }

    private String newUser() {
        var user = new ManageOrdersUser();
        user.setUsername("user-" + id());
        user.setPassword("unused");
        return userRepository.save(user).getUsername();
    }

    private String newProduct(long stock) {
        return newProduct("P-" + id(), stock);
    }

    private String newProduct(String code, long stock) {
        return newProduct(code, stock, "1.00", 22);
    }

    private String newProduct(String code, long stock, String price, Integer vat) {
        var product = new Product();
        product.setCode(code);
        product.setPrice(price == null ? null : new java.math.BigDecimal(price));
        product.setVat(vat);
        product.setDiscount(stock);
        return productRepository.save(product).getCode();
    }

    private void setStock(String code, long stock) {
        var product = productRepository.findByCode(code).orElseThrow();
        product.setDiscount(stock);
        productRepository.save(product);
    }

    private Long stock(String code) {
        return productRepository.findByCode(code).orElseThrow().getDiscount();
    }

    private static OrderDTO order(String username, String code, long quantity) {
        var order = new OrderDTO();
        order.setUsername(username);
        order.setProducts(Set.of(productLine(code, quantity)));
        return order;
    }

    private static ProductDTO productLine(String code, long quantity) {
        var product = new ProductDTO();
        product.setCode(code);
        product.setQuantity(quantity);
        product.setPrice(java.math.BigDecimal.ONE);
        return product;
    }

    private static String id() {
        return UUID.randomUUID().toString();
    }
}
