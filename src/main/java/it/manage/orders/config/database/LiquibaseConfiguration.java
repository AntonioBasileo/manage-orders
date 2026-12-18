package it.manage.orders.config.database;

import liquibase.integration.spring.SpringLiquibase;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.liquibase.autoconfigure.LiquibaseProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.CollectionUtils;

import javax.sql.DataSource;
import java.util.List;

/**
 * Configurazione di Liquibase, che crea e aggiorna le tabelle dello schema {@code manage-orders.db.schema}
 * all'avvio dell'applicazione. Hibernate non modifica lo schema: ogni variazione delle entità richiede un
 * nuovo script in {@code db/changelog/changes}.
 * <p>
 * L'esecuzione è governata da {@code spring.liquibase.enabled} (env var {@code LIQUIBASE_ENABLED}),
 * abilitata per default; da disabilitata nessun changeset viene eseguito e le tabelle vanno gestite a mano.
 * Changelog, schema e parametri sono letti da {@code spring.liquibase.*}. Spring Boot riconosce il bean
 * {@link SpringLiquibase} come inizializzatore del database, così JPA parte solo dopo la migrazione.
 *
 * @author Antonio Basileo
 */
@Configuration
@ConditionalOnBooleanProperty(name = "spring.liquibase.enabled")
@EnableConfigurationProperties(LiquibaseProperties.class)
public class LiquibaseConfiguration {

    @Bean
    public SpringLiquibase liquibase(DataSource dataSource, LiquibaseProperties properties) {
        SpringLiquibase liquibase = new SpringLiquibase();
        liquibase.setDataSource(dataSource);
        liquibase.setChangeLog(properties.getChangeLog());
        liquibase.setDefaultSchema(properties.getDefaultSchema());
        liquibase.setLiquibaseSchema(properties.getLiquibaseSchema());
        liquibase.setLiquibaseTablespace(properties.getLiquibaseTablespace());
        liquibase.setDatabaseChangeLogTable(properties.getDatabaseChangeLogTable());
        liquibase.setDatabaseChangeLogLockTable(properties.getDatabaseChangeLogLockTable());
        liquibase.setChangeLogParameters(properties.getParameters());
        liquibase.setContexts(join(properties.getContexts()));
        liquibase.setLabelFilter(join(properties.getLabelFilter()));
        liquibase.setDropFirst(properties.isDropFirst());
        liquibase.setClearCheckSums(properties.isClearChecksums());
        liquibase.setAnalyticsEnabled(properties.getAnalyticsEnabled());
        return liquibase;
    }

    private static @Nullable String join(@Nullable List<String> values) {
        return CollectionUtils.isEmpty(values) ? null : String.join(",", values);
    }
}
