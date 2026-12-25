package com.chipsupply;

import com.chipsupply.mapper.InventoryMapper;
import com.chipsupply.service.InventoryService;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringJUnitConfig(DocumentConsistencyMysqlTest.Config.class)
@EnabledIfEnvironmentVariable(named="CHIP_TEST_DB_URL", matches=".*chip_reliability_test_[0-9a-f]{12}.*")
@Transactional
class WarningPageMysqlTest {
    @Autowired InventoryService inventory;
    @Autowired InventoryMapper inventoryMapper;
    @Autowired JdbcTemplate jdbc;

    @Test void overviewKeepsTotalWithOnlyFourWarningDetails() {
        long existing = inventoryMapper.stockSummary().warning();
        assertEquals(10000, jdbc.update("""
            INSERT INTO part(id,part_code,name,purchase_price,stock_warning_value)
            WITH digits AS (SELECT 0 n UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3
                            UNION ALL SELECT 4 UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7
                            UNION ALL SELECT 8 UNION ALL SELECT 9),
                 numbers AS (SELECT 800000+a.n+10*b.n+100*c.n+1000*d.n id
                             FROM digits a CROSS JOIN digits b CROSS JOIN digits c CROSS JOIN digits d)
            SELECT id,CONCAT('HOME-',id),'Overview chip',2,10 FROM numbers
            """));
        assertEquals(10000, jdbc.update("""
            INSERT INTO inventory(part_id,current_quantity,safety_stock)
            SELECT id,3,5 FROM part WHERE id BETWEEN 800000 AND 809999
            """));
        var page = inventory.pageInventoriesWithPart(new Page<>(1,4), null, null, true);
        assertEquals(existing + 10000, page.getTotal());
        assertEquals(4, page.getRecords().size());
    }

    @Test void warningFilterAppliesBeforeCountingAndPaging() {
        jdbc.update("INSERT INTO part(id,part_code,name,purchase_price,stock_warning_value) VALUES"
                + "(98101,'WP-1','WarningPart one',2,10),(98102,'WP-2','WarningPart two',2,10)");
        jdbc.update("INSERT INTO inventory(part_id,current_quantity,safety_stock) VALUES(98101,3,5),(98102,6,5)");
        var page = inventory.pageInventoriesWithPart(
                new Page<>(2,1),"WarningPart",null,true);
        assertEquals(2, page.getTotal());
        assertEquals(98102L, page.getRecords().get(0).getPartId());
        jdbc.update("UPDATE inventory SET current_quantity=10 WHERE part_id=98102");
        assertEquals(0,inventory.pageInventoriesWithPart(
                new Page<>(1,1),"WP-2",null,true).getTotal());
    }
}
