package com.chipsupply;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.URI;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfEnvironmentVariable(named="CHIP_TEST_DB_URL", matches=".*chip_reliability_test_[0-9a-f]{12}.*")
class FlywayMigrationMysqlTest {
    private static String urlFor(String database) {
        String original = System.getenv("CHIP_TEST_DB_URL");
        URI uri = URI.create(original.substring("jdbc:".length()));
        String query = uri.getQuery() == null ? "" : "?" + uri.getQuery();
        return "jdbc:mysql://" + uri.getHost() + ":" + uri.getPort() + "/" + database + query;
    }

    private static String originalDatabase() {
        String original = System.getenv("CHIP_TEST_DB_URL");
        return URI.create(original.substring("jdbc:".length())).getPath().substring(1);
    }

    private static String createSchema(String prefix) throws Exception {
        String database = prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        try (Connection connection = DriverManager.getConnection(
                urlFor(originalDatabase()).replace("/" + originalDatabase(), "/"),
                System.getenv("CHIP_TEST_DB_USER"), System.getenv("CHIP_TEST_DB_PASSWORD"));
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE `" + database + "` CHARACTER SET utf8mb4");
        }
        return database;
    }

    private static void dropSchema(String database) throws Exception {
        try (Connection connection = DriverManager.getConnection(
                urlFor(originalDatabase()).replace("/" + originalDatabase(), "/"),
                System.getenv("CHIP_TEST_DB_USER"), System.getenv("CHIP_TEST_DB_PASSWORD"));
             Statement statement = connection.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS `" + database + "`");
        }
    }

    private static Flyway flyway(String database) {
        return migrations(database).load();
    }

    private static org.flywaydb.core.api.configuration.FluentConfiguration migrations(String database) {
        return Flyway.configure()
                .dataSource(urlFor(database), System.getenv("CHIP_TEST_DB_USER"), System.getenv("CHIP_TEST_DB_PASSWORD"))
                .locations("classpath:db/migration")
                .baselineOnMigrate(false).baselineVersion("1").validateOnMigrate(true).cleanDisabled(true);
    }

    @Test
    void upgradedQuotesRememberReversalsAndIgnoreUnrelatedEdits() throws Exception {
        String database = createSchema("chip_quote_history_");
        try {
            migrations(database).target("3").load().migrate();
            JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                    urlFor(database), System.getenv("CHIP_TEST_DB_USER"), System.getenv("CHIP_TEST_DB_PASSWORD")));
            jdbc.update("INSERT INTO supplier(id,supplier_code,name,status) VALUES(1,'S','Supplier',1)");
            jdbc.update("INSERT INTO part(part_code,name,purchase_price,supplier_id) VALUES('P','Chip',10,1)");
            flyway(database).migrate();
            jdbc.update("UPDATE part SET purchase_price=19");
            jdbc.update("UPDATE part SET purchase_price=10");
            jdbc.update("UPDATE part SET description='notes', purchase_price=10");
            jdbc.update("UPDATE supplier SET status=2");
            jdbc.update("UPDATE supplier SET status=1");
            jdbc.update("UPDATE supplier SET contact_person='Buyer'");
            assertEquals(2L, jdbc.queryForObject("SELECT quote_revision FROM part", Long.class));
            assertEquals(2L, jdbc.queryForObject("SELECT quote_revision FROM supplier", Long.class));
        } finally {
            dropSchema(database);
        }
    }

    private static void assertUpgraded(JdbcTemplate jdbc) {
        assertEquals(2, jdbc.queryForObject("""
                SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics
                WHERE table_schema=DATABASE() AND table_name='outbox_event'
                  AND index_name IN ('ix_outbox_claim','ix_outbox_expiry')
                """, Integer.class));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema=DATABASE() AND table_name='inventory' AND column_name='version'
                """, Integer.class));
        for (String column : new String[]{"lease_token", "lease_until", "delivery_revision"}) {
            assertEquals(1, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM information_schema.columns
                    WHERE table_schema=DATABASE() AND table_name='outbox_event' AND column_name=?
                    """, Integer.class, column));
        }
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema=DATABASE() AND table_name='goods_receipt_batch_line' AND column_name='order_id'
                """, Integer.class));
        assertEquals(2, jdbc.queryForObject("""
                SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics
                WHERE table_schema=DATABASE() AND index_name IN ('ix_analytics_order_window','ix_analytics_outbound_history')
                """, Integer.class));
        assertEquals(2, jdbc.queryForObject("""
                SELECT COUNT(DISTINCT constraint_name) FROM information_schema.table_constraints
                WHERE constraint_schema=DATABASE() AND table_name='goods_receipt_batch_line'
                  AND constraint_name IN ('fk_receipt_batch_line_batch_order','fk_receipt_batch_line_detail_order')
                """, Integer.class));
    }

    private static com.chipsupply.init.DatabaseInitializer initializer(JdbcTemplate jdbc) {
        var initializer = new com.chipsupply.init.DatabaseInitializer(
                jdbc, new DataSourceTransactionManager(jdbc.getDataSource()));
        ReflectionTestUtils.setField(initializer, "enabled", true);
        ReflectionTestUtils.setField(initializer, "seedData", true);
        return initializer;
    }

    @Test
    void emptyDatabaseMigratesFromBaselineAndValidatesAgain() throws Exception {
        String database = createSchema("chip_flyway_fresh_");
        try {
            Flyway flyway = flyway(database);
            flyway.migrate();
            assertEquals(0, flyway.info().pending().length);
            assertEquals(0, flyway.migrate().migrationsExecuted);
            assertUpgraded(new JdbcTemplate(new DriverManagerDataSource(
                    urlFor(database), System.getenv("CHIP_TEST_DB_USER"), System.getenv("CHIP_TEST_DB_PASSWORD"))));
            flyway.validate();
        } finally {
            dropSchema(database);
        }
    }

    @Test
    void seedInitializationRejectsAnUnmigratedSchemaWithAUsefulMessage() throws Exception {
        String database = createSchema("chip_no_flyway_");
        try {
            JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                    urlFor(database), System.getenv("CHIP_TEST_DB_USER"), System.getenv("CHIP_TEST_DB_PASSWORD")));
            Exception error = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                    () -> initializer(jdbc).run(new org.springframework.boot.DefaultApplicationArguments(new String[0])));
            assertTrue(error.getMessage().contains("CHIP_FLYWAY_ENABLED=true"));
        } finally {
            dropSchema(database);
        }
    }

    @Test
    void seedInitializationRejectsBaselineWithoutFlywayHistory() throws Exception {
        String database = createSchema("chip_no_history_");
        try {
            DriverManagerDataSource source = new DriverManagerDataSource(
                    urlFor(database), System.getenv("CHIP_TEST_DB_USER"), System.getenv("CHIP_TEST_DB_PASSWORD"));
            new ResourceDatabasePopulator(new ClassPathResource("db/migration/V1__baseline_schema.sql")).execute(source);
            JdbcTemplate jdbc = new JdbcTemplate(source);
            Exception error = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                    () -> initializer(jdbc).run(new org.springframework.boot.DefaultApplicationArguments(new String[0])));
            assertTrue(error.getMessage().contains("数据库迁移不完整"));
        } finally {
            dropSchema(database);
        }
    }

    @Test
    void seedInitializationRejectsMissingMigratedObject() throws Exception {
        String database = createSchema("chip_schema_drift_");
        try {
            Flyway flyway = flyway(database);
            flyway.migrate();
            DriverManagerDataSource source = new DriverManagerDataSource(
                    urlFor(database), System.getenv("CHIP_TEST_DB_USER"), System.getenv("CHIP_TEST_DB_PASSWORD"));
            JdbcTemplate jdbc = new JdbcTemplate(source);
            jdbc.execute("DROP VIEW inventory_warning_view");
            var databaseInitializer = initializer(jdbc);
            ReflectionTestUtils.setField(databaseInitializer, "seedData", false);
            Exception error = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                    () -> databaseInitializer.run(new org.springframework.boot.DefaultApplicationArguments(new String[0])));
            assertTrue(error.getMessage().contains("数据库迁移不完整"));
        } finally {
            dropSchema(database);
        }
    }
}
