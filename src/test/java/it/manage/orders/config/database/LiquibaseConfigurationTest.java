package it.manage.orders.config.database;

import liquibase.integration.spring.SpringLiquibase;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.liquibase.autoconfigure.LiquibaseAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifica, insieme all'autoconfigurazione di Spring Boot, che {@code spring.liquibase.enabled} decida da sola
 * se esiste un bean Liquibase. Il changelog non viene eseguito: se ne occupano i test di migrazione.
 */
class LiquibaseConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(LiquibaseAutoConfiguration.class))
            .withUserConfiguration(LiquibaseConfiguration.class)
            .withBean(DataSource.class, LiquibaseConfigurationTest::dataSource)
            .withBean(BeanPostProcessor.class, () -> new BeanPostProcessor() {
                @Override
                public Object postProcessBeforeInitialization(Object bean, String beanName) {
                    if (bean instanceof SpringLiquibase liquibase) {
                        liquibase.setShouldRun(false);
                    }
                    return bean;
                }
            })
            .withPropertyValues(
                    "spring.liquibase.change-log=classpath:db/changelog/db.changelog-master.yaml",
                    "spring.liquibase.default-schema=shop",
                    "spring.liquibase.parameters.schema=shop",
                    "spring.liquibase.contexts=test");

    @Test
    void shouldNotCreateAnyLiquibaseBeanWhenDisabled() {
        contextRunner
                .withPropertyValues("spring.liquibase.enabled=false")
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(SpringLiquibase.class));
    }

    @Test
    void shouldCreateTheOnlyLiquibaseBeanFromTheSpringProperties() {
        contextRunner
                .withPropertyValues("spring.liquibase.enabled=true")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(SpringLiquibase.class);
                    var liquibase = context.getBean(SpringLiquibase.class);
                    assertThat(liquibase.getChangeLog()).isEqualTo("classpath:db/changelog/db.changelog-master.yaml");
                    assertThat(liquibase.getDefaultSchema()).isEqualTo("shop");
                    assertThat(liquibase.getContexts()).isEqualTo("test");
                });
    }

    private static DataSource dataSource() {
        var dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:liquibase-configuration");
        return dataSource;
    }
}
