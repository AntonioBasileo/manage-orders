package it.manage.orders.config.database;

import liquibase.Contexts;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Esegue il changelog di produzione su un database con lo schema precedente alla modifica.
 */
class LiquibaseMigrationTest {

    @Test
    void shouldUpgradeAnExistingDatabase() throws Exception {
        try (var connection = database()) {
            var jdbc = schema(connection, "");
            jdbc.update("insert into app_user values ('old', 'AppUser')");
            jdbc.update("insert into app_user values ('shop', 'ManageOrdersUser')");
            jdbc.update("insert into orders (id) values (1)");

            migrate(connection);
            migrate(connection);

            assertThat(jdbc.queryForList("select dtype from app_user", String.class))
                    .containsOnly("ManageOrdersUser");
            jdbc.update("insert into orders (id, order_key) values (2, 'k')");
            jdbc.update("insert into orders (id) values (3)");
            assertThatThrownBy(() -> jdbc.update("insert into orders (id, order_key) values (4, 'k')"))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Test
    void shouldAcceptASchemaAlreadyUpToDate() throws Exception {
        try (var connection = database()) {
            var jdbc = schema(connection, ", order_key varchar(255)");

            migrate(connection);

            assertThat(jdbc.queryForObject("select count(*) from product", Integer.class)).isPositive();
        }
    }

    @Test
    void shouldCreateEveryTableAndTheCatalogOnAnEmptyDatabase() throws Exception {
        try (var connection = database()) {
            var jdbc = jdbc(connection);

            migrate(connection);
            migrate(connection);

            assertThat(jdbc.queryForList("select code from product order by code", String.class))
                    .containsExactly("P001", "P002", "P003", "P004");
            assertThat(jdbc.queryForList(
                    "select lower(table_name) from information_schema.tables where table_schema = 'PUBLIC'",
                    String.class))
                    .contains("app_user", "user_roles", "product", "orders", "order_product",
                            "manage_orders_dead_letter", "tab_partitions");
            assertThat(jdbc.queryForObject("select count(*) from DATABASECHANGELOG", Integer.class)).isEqualTo(9);
        }
    }

    @Test
    void shouldNeitherDuplicateNorRestoreTheCatalogInsertedByTheOldChangelog() throws Exception {
        try (var connection = database()) {
            var jdbc = jdbc(connection);
            jdbc.execute("create table product (code varchar(255) primary key, description clob, "
                    + "discount bigint, price decimal(10,2), vat int)");
            update(connection, "db/legacy/master.xml");
            // modifiche fatte dopo il primo inserimento
            jdbc.update("delete from product where code in ('P001', 'P002', 'P003', 'P004')");

            migrate(connection);

            assertThat(jdbc.queryForObject("select count(*) from product", Integer.class)).isZero();
            assertThat(executionType(jdbc, "006-insert-products-v1")).isEqualTo("MARK_RAN");
        }
    }

    @Test
    void shouldNotInsertTheCatalogOverProductsAlreadyThere() throws Exception {
        try (var connection = database()) {
            var jdbc = schema(connection, "");
            jdbc.update("insert into product (code, price) values ('P001', 1)");

            migrate(connection);

            assertThat(jdbc.queryForList("select code from product", String.class)).containsExactly("P001");
            assertThat(jdbc.queryForObject("select price from product", java.math.BigDecimal.class))
                    .isEqualByComparingTo("1");
            assertThat(executionType(jdbc, "006-insert-products-v1")).isEqualTo("MARK_RAN");
        }
    }

    @Test
    void shouldAddTheMissingConstraintToAnExistingOrderKeyColumn() throws Exception {
        try (var connection = database()) {
            var jdbc = schema(connection, ", order_key varchar(255)");

            migrate(connection);

            assertThat(executionType(jdbc, "007-add-orders-order-key-v1")).isEqualTo("MARK_RAN");
            assertThat(executionType(jdbc, "008-add-orders-order-key-constraint-v1")).isEqualTo("EXECUTED");
            jdbc.update("insert into orders (id, order_key) values (1, 'k')");
            assertThatThrownBy(() -> jdbc.update("insert into orders (id, order_key) values (2, 'k')"))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    private static String executionType(JdbcTemplate jdbc, String changeSetId) {
        return jdbc.queryForObject("select exectype from DATABASECHANGELOG where id = ?", String.class, changeSetId);
    }

    private static Connection database() throws Exception {
        return DriverManager.getConnection("jdbc:h2:mem:migration-" + UUID.randomUUID() + ";MODE=MySQL", "sa", "");
    }

    private static JdbcTemplate jdbc(Connection connection) {
        return new JdbcTemplate(new SingleConnectionDataSource(connection, true));
    }

    private static JdbcTemplate schema(Connection connection, String extraOrderColumns) {
        var jdbc = jdbc(connection);
        jdbc.execute("create table product (code varchar(255) primary key, description clob, "
                + "discount bigint, price decimal(10,2), vat int)");
        jdbc.execute("create table orders (id bigint primary key" + extraOrderColumns + ")");
        jdbc.execute("create table app_user (username varchar(255) primary key, dtype varchar(31))");
        return jdbc;
    }

    private static void migrate(Connection connection) throws Exception {
        update(connection, "db/changelog/db.changelog-master.yaml");
    }

    private static void update(Connection connection, String changelog) throws Exception {
        var database = DatabaseFactory.getInstance()
                .findCorrectDatabaseImplementation(new JdbcConnection(connection));
        var liquibase = new Liquibase(changelog, new ClassLoaderResourceAccessor(), database);
        liquibase.setChangeLogParameter("schema", "PUBLIC");
        liquibase.update(new Contexts("test"));
    }
}
