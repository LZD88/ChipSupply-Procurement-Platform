package com.chipsupply;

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
    @Autowired JdbcTemplate jdbc;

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
