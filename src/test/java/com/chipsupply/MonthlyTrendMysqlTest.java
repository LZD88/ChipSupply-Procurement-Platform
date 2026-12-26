package com.chipsupply;

import com.chipsupply.controller.StatisticsController;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringJUnitConfig({DocumentConsistencyMysqlTest.Config.class, StatisticsController.class})
@EnabledIfEnvironmentVariable(named="CHIP_TEST_DB_URL", matches=".*chip_reliability_test_[0-9a-f]{12}.*")
@Transactional
class MonthlyTrendMysqlTest {
    @Autowired StatisticsController statistics;
    @Autowired JdbcTemplate jdbc;

    @Test void trendAggregatesByCalendarMonthAndRespectsDayAndDeletionBoundaries() {
        assertEquals(10000, jdbc.update("""
            INSERT INTO purchase_order(order_number,total_amount,order_time)
            WITH digits AS (SELECT 0 n UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3
                            UNION ALL SELECT 4 UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7
                            UNION ALL SELECT 8 UNION ALL SELECT 9)
            SELECT CONCAT('TREND-',a.n,b.n,c.n,d.n), 10.99,
                   IF(a.n<5,'2026-12-31 23:59:59','2027-01-01 00:00:00')
              FROM digits a CROSS JOIN digits b CROSS JOIN digits c CROSS JOIN digits d
            """));
        jdbc.update("""
            INSERT INTO purchase_order(order_number,total_amount,order_time,deleted) VALUES
            ('OUTSIDE',10,'2026-07-31 23:59:59',0), ('BEGIN',NULL,'2026-08-01 00:00:00',0),
            ('DELETED',30,'2026-12-10 00:00:00',1), ('AFTER',40,'2027-01-02 00:00:00',0)
            """);
        var end = LocalDate.of(2027, 1, 1);
        var months = statistics.getMonthlyTrend(null, end).getData();
        assertEquals(List.of("2026-08", "2026-12", "2027-01"),
                months.stream().map(row -> row.get("month")).toList());
        assertEquals(0, ((BigDecimal) months.get(0).get("totalAmount")).signum());
        for (var row : months.subList(1, 3)) {
            assertEquals(5000L, ((Number) row.get("orderCount")).longValue());
            assertEquals(0, new BigDecimal("54950.00").compareTo((BigDecimal) row.get("totalAmount")));
        }
        assertEquals(List.of(months.get(2)), statistics.getMonthlyTrend(end, end).getData());
    }
}
