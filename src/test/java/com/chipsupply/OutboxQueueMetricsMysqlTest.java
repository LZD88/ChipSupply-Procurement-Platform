package com.chipsupply;

import com.chipsupply.infrastructure.OutboxQueueMetrics;
import io.micrometer.prometheus.PrometheusConfig;
import io.micrometer.prometheus.PrometheusMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.sql.DriverManager;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="CHIP_TEST_DB_URL", matches=".*chip_reliability_test_[0-9a-f]{12}.*")
class OutboxQueueMetricsMysqlTest {
    @Test void reportsCurrentDepthAndReadyAgeAndMarksLostSamplesUnknown() throws Exception {
        var registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        try (var connection = DriverManager.getConnection(System.getenv("CHIP_TEST_DB_URL"),
                System.getenv("CHIP_TEST_DB_USER"), System.getenv("CHIP_TEST_DB_PASSWORD"))) {
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            connection.setAutoCommit(false);
            jdbc.update("DELETE FROM outbox_event");
            var metrics = new OutboxQueueMetrics(jdbc, registry);
            assertTrue(Double.isNaN(registry.get("chipsupply.outbox.pending").gauge().value()));
            jdbc.update("""
                    INSERT INTO outbox_event(event_id,aggregate_type,aggregate_id,event_type,trace_id,status,
                                             retry_count,next_attempt_at) VALUES
                    ('a','o','1','t','t','PENDING',0,NOW()-INTERVAL 60 SECOND),
                    ('b','o','1','t','t','PENDING',1,NOW()+INTERVAL 5 MINUTE),
                    ('c','o','1','t','t','DEAD',8,NOW()-INTERVAL 2 DAY),
                    ('d','o','1','t','t','PROCESSING',1,NOW()-INTERVAL 2 DAY),
                    ('e','o','1','t','t','PUBLISHED',1,NOW()-INTERVAL 2 DAY)
                    """);
            metrics.sample();
            var exported = registry.getPrometheusRegistry();
            assertEquals(2.0, exported.getSampleValue("chipsupply_outbox_pending"));
            assertEquals(1.0, exported.getSampleValue("chipsupply_outbox_retrying"));
            assertEquals(1.0, exported.getSampleValue("chipsupply_outbox_dead"));
            assertTrue(exported.getSampleValue("chipsupply_outbox_oldest_wait_seconds") >= 60);
            jdbc.update("DELETE FROM outbox_event WHERE event_id='a'");
            metrics.sample();
            assertEquals(0.0, exported.getSampleValue("chipsupply_outbox_oldest_wait_seconds"));
            connection.rollback();
            connection.close();
            metrics.sample();
            assertTrue(Double.isNaN(exported.getSampleValue("chipsupply_outbox_pending")));
        } finally {
            registry.close();
        }
    }
}
