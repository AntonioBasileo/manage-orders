package it.manage.orders.config;

import it.manage.orders.config.kafka.KafkaConsumerConfig;
import it.manage.orders.config.kafka.KafkaProducerConfig;
import it.manage.orders.utility.CustomDeserializer;
import it.manage.orders.utility.CustomSerializer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.core.ConsumerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Sicurezza delle connessioni come risulta dal profilo {@code remote} di produzione, senza broker né database.
 */
class RemoteProfileSecurityTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(context -> {
                try {
                    // in coda: le proprietà dei singoli test prevalgono su quelle del profilo
                    new YamlPropertySourceLoader()
                            .load("remote", new ClassPathResource("application-remote.yml"))
                            .forEach(context.getEnvironment().getPropertySources()::addLast);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            })
            .withConfiguration(AutoConfigurations.of(KafkaAutoConfiguration.class))
            .withUserConfiguration(KafkaConsumerConfig.class, KafkaProducerConfig.class, JacksonConfig.class,
                    CustomSerializer.class, CustomDeserializer.class);

    @Test
    void shouldAuthenticateEveryKafkaClientWithSaslOverTls() {
        contextRunner.withPropertyValues("KAFKA_PWD=test-only").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(clientProperties(context)).hasSize(4).allSatisfy(properties -> {
                assertThat(properties).containsEntry("security.protocol", "SASL_SSL")
                        .containsEntry("sasl.mechanism", "SCRAM-SHA-512");
                assertThat(properties.get("sasl.jaas.config").toString())
                        .contains("ScramLoginModule required", "username=\"manage_orders_user\"",
                                "password=\"test-only\"");
            });
        });
    }

    @Test
    void shouldBuildAJaasConfigurationThatKafkaAccepts() {
        contextRunner.withPropertyValues("KAFKA_USR=shop", "KAFKA_PWD=p;w d=1").run(context -> {
            @SuppressWarnings("unchecked")
            ProducerFactory<String, Object> factory =
                    context.getBean("retryableTopicProducerFactory", ProducerFactory.class);
            var properties = factory.getConfigurationProperties();

            assertThat(properties.get("sasl.jaas.config").toString()).contains("username=\"shop\"");
            // il costruttore legge la configurazione JAAS senza contattare il broker
            new KafkaProducer<>(properties, factory.getKeySerializerSupplier().get(),
                    factory.getValueSerializerSupplier().get()).close();
        });
    }

    @Test
    void shouldAllowABrokerWithoutTlsOnlyWhenRequested() {
        contextRunner.withPropertyValues("KAFKA_SECURITY_PROTOCOL=PLAINTEXT").run(context ->
                assertThat(clientProperties(context)).allSatisfy(properties ->
                        assertThat(properties).containsEntry("security.protocol", "PLAINTEXT")));
    }

    @Test
    void shouldRequireTlsTowardsTheDatabaseByDefault() {
        contextRunner.run(context -> assertThat(context.getEnvironment().getProperty("spring.datasource.url"))
                .endsWith("/manage-orders?sslMode=REQUIRED"));
    }

    @Test
    void shouldLetTheDatabaseSslModeBeOverridden() {
        contextRunner.withPropertyValues("DB_SSL_MODE=VERIFY_IDENTITY").run(context ->
                assertThat(context.getEnvironment().getProperty("spring.datasource.url"))
                        .endsWith("?sslMode=VERIFY_IDENTITY"));
    }

    // consumer, i due producer e l'admin
    private static List<Map<String, Object>> clientProperties(ApplicationContext context) {
        return List.of(
                context.getBean(ConsumerFactory.class).getConfigurationProperties(),
                context.getBean("producerFactory", ProducerFactory.class).getConfigurationProperties(),
                context.getBean("retryableTopicProducerFactory", ProducerFactory.class).getConfigurationProperties(),
                context.getBean(KafkaAdmin.class).getConfigurationProperties());
    }
}
