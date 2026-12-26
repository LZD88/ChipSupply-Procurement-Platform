package com.chipsupply;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.chipsupply.service.PurchaseOrderService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringJUnitConfig(DocumentConsistencyMysqlTest.Config.class)
@EnabledIfEnvironmentVariable(named="CHIP_TEST_DB_URL", matches=".*chip_reliability_test_[0-9a-f]{12}.*")
@Transactional
class OrderStatisticsMysqlTest {
    @Autowired PurchaseOrderService orders;
    @Autowired JdbcTemplate jdbc;

    @Test void dailyTotalsKeepCentsAndAgreeWithOrderPagesAtMidnight() {
        LocalDate day = LocalDate.of(2026, 10, 31);
        jdbc.update("""
            INSERT INTO purchase_order(order_number,total_amount,status,order_time) VALUES
            ('DAY-A',10.99,4,'2026-10-31 23:59:59'),
            ('DAY-B',5.50,1,'2026-11-01 00:00:00')
            """);
        var totals = orders.getOrderStatistics(day, day);
        assertEquals(1, totals.getTotalOrders());
        assertEquals(0, new BigDecimal("10.99").compareTo(totals.getTotalAmount()));
        assertEquals(1, totals.getCompletedOrders());
        assertEquals(0, totals.getPendingOrders());
        var page = orders.pageOrders(new Page<>(1, 10), null, null, day, day);
        assertEquals(totals.getTotalOrders(), page.getTotal());
        assertEquals("DAY-A", page.getRecords().get(0).getOrderNumber());
        var next = orders.getOrderStatistics(day.plusDays(1), day.plusDays(1));
        assertEquals(1, next.getTotalOrders());
        assertEquals(0, new BigDecimal("5.50").compareTo(next.getTotalAmount()));
    }
}
