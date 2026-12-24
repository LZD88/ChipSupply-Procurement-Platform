package com.chipsupply;

import com.chipsupply.controller.SupplierController;
import com.chipsupply.service.impl.SupplierServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

@SpringJUnitConfig({DocumentConsistencyMysqlTest.Config.class, SupplierServiceImpl.class, SupplierController.class})
@EnabledIfEnvironmentVariable(named="CHIP_TEST_DB_URL", matches=".*chip_reliability_test_[0-9a-f]{12}.*")
@Transactional
class SupplierPageMysqlTest {
    @Autowired SupplierController controller;
    @Autowired JdbcTemplate jdbc;

    @Test void filteredPagesAreStableAndNamesExcludeDeletedSuppliers() {
        jdbc.update("INSERT INTO supplier(id,supplier_code,name,deleted,create_time) VALUES "
            + "(97101,'SRC1','Lookup-A',0,NOW()),(97102,'SRC2','Lookup-B',0,NOW()),"
            + "(97103,'SRC3','Lookup-C',1,NOW())");
        var page = controller.page(2L, 1L, "Lookup-", null, null).getData();
        assertEquals(2, page.getTotal());
        assertEquals(97101L, page.getRecords().get(0).getId());
        assertEquals(List.of(new SupplierController.SupplierName(97102L, "Lookup-B")),
            controller.names(List.of(97103L,97102L,97102L)).getData());
        assertNull(controller.names(List.of(-1L)).getData());
    }
}
