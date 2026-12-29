package com.chipsupply.infrastructure;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;
import java.util.function.ToDoubleFunction;

/** Each replica observes the same database. Aggregate these gauges with max, never sum. */
@Component
public class OutboxQueueMetrics {
    private static final Logger log = LoggerFactory.getLogger(OutboxQueueMetrics.class);
    private static final long MAX_AGE = TimeUnit.SECONDS.toNanos(45);
    private record Sample(long pending, long retrying, long dead, long oldest, long sampledAt) {}

    private final JdbcTemplate jdbc;
    private volatile Sample latest;

    public OutboxQueueMetrics(JdbcTemplate jdbc, MeterRegistry registry) {
        this.jdbc = jdbc;
        gauge(registry, "chipsupply.outbox.pending", Sample::pending);
        gauge(registry, "chipsupply.outbox.retrying", Sample::retrying);
        gauge(registry, "chipsupply.outbox.dead", Sample::dead);
        gauge(registry, "chipsupply.outbox.oldest.wait.seconds", Sample::oldest);
    }

    private void gauge(MeterRegistry registry, String name, ToDoubleFunction<Sample> read) {
        Gauge.builder(name, this, metrics -> {
            Sample sample = metrics.latest;
            return sample == null || System.nanoTime() - sample.sampledAt() > MAX_AGE
                    ? Double.NaN : read.applyAsDouble(sample);
        }).register(registry);
    }

    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(fixedDelay = 15000, initialDelay = 15000)
    public void sample() {
        try {
            latest = jdbc.queryForObject("""
                    SELECT COUNT(IF(status='PENDING',1,NULL)),
                           COUNT(IF(status='PENDING' AND retry_count>0,1,NULL)),
                           COUNT(IF(status='DEAD',1,NULL)),
                           COALESCE(GREATEST(0,TIMESTAMPDIFF(SECOND,
                               MIN(IF(status='PENDING',next_attempt_at,NULL)),NOW())),0)
                    FROM outbox_event WHERE status IN ('PENDING','DEAD')
                    """, (rs, row) -> new Sample(rs.getLong(1), rs.getLong(2), rs.getLong(3),
                            rs.getLong(4), System.nanoTime()));
        } catch (DataAccessException error) {
            latest = null;
            log.warn("Outbox queue sample unavailable: {}", error.getClass().getSimpleName());
        }
    }
}
