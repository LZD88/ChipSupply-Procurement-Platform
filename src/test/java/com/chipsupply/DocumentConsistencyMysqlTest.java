package com.chipsupply;

import com.chipsupply.common.exception.DocumentConflictException;
import com.chipsupply.common.exception.BusinessException;
import com.chipsupply.common.exception.GlobalExceptionHandler;
import com.chipsupply.config.MyBatisPlusConfig;
import com.chipsupply.controller.PurchaseOrderController;
import com.chipsupply.entity.*;
import com.chipsupply.infrastructure.RedisHotDataService;
import com.chipsupply.security.AgentOrderPolicy;
import com.chipsupply.service.*;
import com.chipsupply.service.impl.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@SpringJUnitConfig(DocumentConsistencyMysqlTest.Config.class)
@EnabledIfEnvironmentVariable(named="CHIP_TEST_DB_URL", matches=".*chip_reliability_test_[0-9a-f]{12}.*")
class DocumentConsistencyMysqlTest {
    @Configuration @EnableTransactionManagement @MapperScan("com.chipsupply.mapper")
    @Import({MyBatisPlusConfig.class, PurchaseOrderServiceImpl.class, InventoryServiceImpl.class,
             BusinessEventService.class, ReconciliationService.class, ProcurementAnalyticsService.class,
             SupplyIntelligenceService.class, GoodsReceiptBatchService.class})
    static class Config {
        @Bean DataSource dataSource() {
            return new DriverManagerDataSource(System.getenv("CHIP_TEST_DB_URL"), System.getenv("CHIP_TEST_DB_USER"), System.getenv("CHIP_TEST_DB_PASSWORD"));
        }
        @Bean JdbcTemplate jdbc(DataSource source) { return new JdbcTemplate(source); }
        @Bean ObjectMapper objectMapper() { return new ObjectMapper().findAndRegisterModules(); }
        @Bean AtomicBoolean failSecondPart() { return new AtomicBoolean(); }
        @Bean RedisHotDataService hotData(AtomicBoolean failSecondPart) {
            RedisHotDataService service = mock(RedisHotDataService.class);
            when(service.withInventoryLock(anyLong(), any())).thenAnswer(call -> {
                if (failSecondPart.get() && call.<Long>getArgument(0) == 2L) throw new IllegalStateException("injected stock failure");
                return call.<Supplier<Boolean>>getArgument(1).get();
            });
            return service;
        }
    }
    @Autowired JdbcTemplate jdbc;
    @Autowired PurchaseOrderService orders;
    @Autowired ReconciliationService reconciliation;
    @Autowired GoodsReceiptBatchService receiptBatches;
    @Autowired InventoryService inventory;
    @Autowired PlatformTransactionManager transactions;
    @Autowired AtomicBoolean failSecondPart;
    @Autowired ProcurementAnalyticsService analytics;
    @Autowired com.chipsupply.mapper.InventoryMapper inventoryMapper;
    @Autowired com.chipsupply.mapper.PartMapper partMapper;
    @Autowired com.chipsupply.mapper.SupplierMapper supplierMapper;
    @Autowired com.chipsupply.mapper.PurchaseOrderMapper orderMapper;
    @Autowired com.chipsupply.mapper.OrderDetailMapper detailMapper;
    @Autowired com.chipsupply.mapper.LogisticsMapper logisticsMapper;

    @BeforeEach void fixture() {
        assertTrue(System.getenv("CHIP_TEST_DB_URL").matches(".*/chip_reliability_test_[0-9a-f]{12}\\?.*"));
        failSecondPart.set(false);
        for (String table : List.of("goods_receipt_batch_line","goods_receipt_batch","event_consumption","outbox_event","business_event","supplier_invoice","goods_receipt","inventory","order_detail","logistics","purchase_order","part","supplier")) jdbc.update("DELETE FROM " + table);
        jdbc.update("INSERT INTO supplier(id,supplier_code,name) VALUES(1,'S-1','Fixture supplier')");
        jdbc.update("INSERT INTO part(id,part_code,name,purchase_price,supplier_id) VALUES(1,'P-1','Part one',2.00,1),(2,'P-2','Part two',2.00,1)");
        for (long id : List.of(1L,2L)) {
            jdbc.update("INSERT INTO purchase_order(id,order_number,total_amount,status) VALUES(?,?,20.00,1)", id,"PO-"+id);
            jdbc.update("INSERT INTO order_detail(order_id,part_id,quantity,unit_price) VALUES(?,1,10,2.00)", id);
        }
    }
    PurchaseOrderWithDetails edit() {
        PurchaseOrderWithDetails order = new PurchaseOrderWithDetails(); order.setId(1L);
        OrderDetailWithPart detail = new OrderDetailWithPart(); detail.setPartId(1L); detail.setQuantity(12); detail.setUnitPrice(new BigDecimal("2.00"));
        order.setOrderDetail(List.of(detail)); return order;
    }
    int status() { return jdbc.queryForObject("SELECT status FROM purchase_order WHERE id=1", Integer.class); }
    int count(String table) { return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class); }

    @Test void approvalBeforeEditRejectsStaleContent() throws Exception {
        var pool=Executors.newFixedThreadPool(2); var holding=new CountDownLatch(1); var release=new CountDownLatch(1);
        try {
            Future<?> approve=pool.submit(() -> new TransactionTemplate(transactions).execute(s -> { orders.updateOrderStatus(1L,2,null); holding.countDown(); await(release); return null; }));
            assertTrue(holding.await(5,TimeUnit.SECONDS));
            Future<?> edit=pool.submit(() -> orders.updateById(edit()));
            Thread.sleep(150); assertFalse(edit.isDone()); release.countDown(); approve.get(5,TimeUnit.SECONDS);
            assertInstanceOf(DocumentConflictException.class, assertThrows(ExecutionException.class, () -> edit.get(5,TimeUnit.SECONDS)).getCause());
            assertEquals(2,status()); assertEquals(10,jdbc.queryForObject("SELECT quantity FROM order_detail WHERE order_id=1",Integer.class));
        } finally { release.countDown(); pool.shutdownNow(); }
    }
    @Test void editBeforeApprovalCommitsWholeDetailsAndAmount() throws Exception {
        var pool=Executors.newFixedThreadPool(2); var holding=new CountDownLatch(1); var release=new CountDownLatch(1);
        try {
            Future<?> edit=pool.submit(() -> new TransactionTemplate(transactions).execute(s -> { orders.updateById(edit()); holding.countDown(); await(release); return null; }));
            assertTrue(holding.await(5,TimeUnit.SECONDS));
            Future<?> approve=pool.submit(() -> orders.updateOrderStatus(1L,2,null));
            Thread.sleep(150); assertFalse(approve.isDone()); release.countDown(); edit.get(5,TimeUnit.SECONDS); approve.get(5,TimeUnit.SECONDS);
            assertEquals(2,status()); assertEquals(new BigDecimal("24.00"),jdbc.queryForObject("SELECT total_amount FROM purchase_order WHERE id=1",BigDecimal.class));
            assertEquals(12,jdbc.queryForObject("SELECT quantity FROM order_detail WHERE order_id=1",Integer.class));
        } finally { release.countDown(); pool.shutdownNow(); }
    }
    @Test void concurrentInvoiceNumberCollisionDoesNotOverwriteWinner() throws Exception {
        var pool=Executors.newFixedThreadPool(2); var start=new CountDownLatch(1);
        try {
            List<Future<Boolean>> results=new ArrayList<>();
            for(long id: List.of(1L,2L)) results.add(pool.submit(() -> { await(start); try { reconciliation.saveInvoice(id,"SHARED-1",10,new BigDecimal("20.00"),null); return true; } catch(DocumentConflictException e) { return false; } }));
            start.countDown(); int successes=0; for(var result:results) if(result.get(10,TimeUnit.SECONDS)) successes++;
            assertEquals(1,successes); assertEquals(1,count("supplier_invoice"));
            long owner=jdbc.queryForObject("SELECT order_id FROM supplier_invoice",Long.class);
            reconciliation.saveInvoice(owner,"SHARED-1",11,new BigDecimal("22.00"),null);
            assertEquals(11,jdbc.queryForObject("SELECT invoice_quantity FROM supplier_invoice",Integer.class));
            assertThrows(DocumentConflictException.class,()->reconciliation.saveInvoice(owner==1?2L:1L,"SHARED-1",999,new BigDecimal("1.00"),null));
            assertEquals(owner,jdbc.queryForObject("SELECT order_id FROM supplier_invoice",Long.class));
            assertEquals(11,jdbc.queryForObject("SELECT invoice_quantity FROM supplier_invoice",Integer.class));
        } finally { start.countDown(); pool.shutdownNow(); }
    }
    @Test void receiptMismatchFailsBeforePostingAndToleranceIsInclusive() {
        jdbc.update("UPDATE purchase_order SET status=3 WHERE id=1");
        reconciliation.saveReceipt(1L,9,new BigDecimal("20.00"),"Receiver","A");
        assertThrows(DocumentConflictException.class,()->orders.updateOrderStatus(1L,4,"A"));
        assertEquals(3,status()); assertEquals(0,count("inventory"));
        reconciliation.saveReceipt(1L,10,new BigDecimal("21.01"),"Receiver","A");
        assertThrows(DocumentConflictException.class,()->orders.updateOrderStatus(1L,4,"A"));
        reconciliation.saveReceipt(1L,10,new BigDecimal("21.00"),"Receiver","A");
        assertTrue(orders.updateOrderStatus(1L,4,"A"));
        assertThrows(DocumentConflictException.class,()->reconciliation.saveReceipt(1L,11,new BigDecimal("22.00"),"Receiver","A"));
        assertEquals(10,jdbc.queryForObject("SELECT current_quantity FROM inventory WHERE part_id=1",Integer.class));
    }
    @Test void simultaneousStoragePostsOnceAndCreatesReceipt() throws Exception {
        jdbc.update("UPDATE purchase_order SET status=3 WHERE id=1");
        var pool=Executors.newFixedThreadPool(2); var start=new CountDownLatch(1);
        try {
            var work=(Callable<Boolean>) () -> { await(start); try{return orders.updateOrderStatus(1L,4,"A");}catch(DocumentConflictException e){return false;} };
            var a=pool.submit(work);var b=pool.submit(work);start.countDown();assertNotEquals(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS));
            assertEquals(4,status()); assertEquals(1,count("goods_receipt"));
            assertEquals(10,jdbc.queryForObject("SELECT current_quantity FROM inventory WHERE part_id=1",Integer.class));
        } finally {start.countDown();pool.shutdownNow();}
    }
    @Test void failureOfSecondMaterialRollsBackStockStatusAndEvents() {
        jdbc.update("UPDATE purchase_order SET status=3,total_amount=40.00 WHERE id=1");
        jdbc.update("INSERT INTO order_detail(order_id,part_id,quantity,unit_price) VALUES(1,2,10,2.00)");
        failSecondPart.set(true);
        assertThrows(IllegalStateException.class,()->orders.updateOrderStatus(1L,4,"A"));
        assertEquals(3,status()); assertEquals(0,count("inventory")); assertEquals(0,count("goods_receipt"));
        assertEquals(0,count("business_event")); assertEquals(0,count("outbox_event"));
    }
    @Test void historicalAuditOnlyReadsAndFindsDiscrepancies() throws Exception {
        jdbc.update("UPDATE purchase_order SET status=4 WHERE id=1");
        String sql=java.nio.file.Files.readString(java.nio.file.Path.of("scripts/audit_document_consistency.sql"));
        assertEquals(1,jdbc.queryForList(sql).size());
        assertEquals(4,status());assertEquals(0,count("inventory"));assertEquals(0,count("goods_receipt"));
    }
    @Test void repeatedSchemaStartupNeverRepairsHistoricalBusinessEvidence() throws Exception {
        jdbc.update("UPDATE purchase_order SET status=4 WHERE id=1");
        var initializer=new com.chipsupply.init.DatabaseInitializer(jdbc,transactions);
        org.springframework.test.util.ReflectionTestUtils.setField(initializer,"enabled",true);
        org.springframework.test.util.ReflectionTestUtils.setField(initializer,"seedData",false);
        initializer.run(new org.springframework.boot.DefaultApplicationArguments(new String[0]));
        initializer.run(new org.springframework.boot.DefaultApplicationArguments(new String[0]));
        assertEquals(0,count("goods_receipt"));assertEquals(0,count("supplier_invoice"));assertEquals(0,count("business_event"));assertEquals(0,count("inventory"));
    }
    @Test void netAnalyticsPaginateAndLegacyForecastRemainsCompatible() {
        jdbc.update("INSERT INTO inventory(part_id,current_quantity,safety_stock) VALUES(1,5,10),(2,1000,10)");
        jdbc.update("UPDATE purchase_order SET status=4,expected_delivery_date=CURDATE(),actual_delivery_date=CURDATE() WHERE id=1");
        jdbc.update("UPDATE purchase_order SET order_time=DATE_SUB(NOW(),INTERVAL 5 DAY) WHERE id=2");
        SupplyIntelligenceService reference=new SupplyIntelligenceService(inventoryMapper,partMapper,supplierMapper,orderMapper,detailMapper,logisticsMapper);
        List<Map<String,Object>> replenishment=(List<Map<String,Object>>)reference.replenishmentForecast().get("items");
        Map<String,Object> first=analytics.page("replenishment",1,1,null,null);
        Map<String,Object> second=analytics.page("replenishment",2,1,null,null);
        assertEquals(first.get("summary"),second.get("summary"));assertEquals(2L,((Number)first.get("total")).longValue());
        assertEquals("replenishment-net-v1",first.get("calculationVersion"));
        Map<String,Object> actual=firstItem(analytics.legacy("replenishment"));
        Map<String,Object> expected=replenishment.stream().filter(r->r.get("partId").equals(actual.get("partId"))).findFirst().orElseThrow();
        for(String field:List.of("dailyDemand","coverageDays","recommendedQuantity","riskScore","reorderPoint","estimatedAmount"))
            assertEquals(0,new BigDecimal(expected.get(field).toString()).compareTo(new BigDecimal(actual.get(field).toString())),field);
        assertNotNull(actual.get("demandBasis"));
        Map<String,Object> expectedRisk=((List<Map<String,Object>>)reference.supplierRiskRadar().get("items")).get(0);
        Map<String,Object> actualRisk=((List<Map<String,Object>>)analytics.page("supplier-risks",1,20,null,null).get("items")).get(0);
        assertEquals(expectedRisk.get("riskScore"),((Number)actualRisk.get("riskScore")).intValue());
        assertEquals(reference.orderAnomalies().get("items") instanceof List<?> l?l.size():-1,((List<?>)analytics.page("order-anomalies",1,20,null,null).get("items")).size());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->analytics.page("replenishment",1,101,null,null));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->analytics.page("replenishment",1,20,null,"MATCHED"));
        assertEquals(1L,((Number)analytics.page("replenishment",1,20,"Part one",null).get("total")).longValue());
    }

    @Test void datedInboundNetsAgainstRealConsumptionAndMovesToStockWhenReceived() {
        var day = java.time.LocalDate.of(2026,12,2);
        var fixed = new ProcurementAnalyticsService(jdbc,java.time.Clock.fixed(
                day.atTime(12,0).toInstant(java.time.ZoneOffset.UTC),java.time.ZoneOffset.UTC));
        jdbc.update("UPDATE part SET lead_time_days=2,stock_warning_value=5,min_order_quantity=10 WHERE id=1");
        jdbc.update("INSERT INTO inventory(part_id,current_quantity,safety_stock) VALUES(1,30,5)");
        jdbc.update("UPDATE purchase_order SET status=3,total_amount=600,expected_delivery_date=?,order_time=? WHERE id=1",
                day.plusDays(2),day.minusDays(5).atStartOfDay());
        jdbc.update("UPDATE order_detail SET quantity=300 WHERE order_id=1");
        jdbc.update("UPDATE purchase_order SET expected_delivery_date=?,order_time=? WHERE id=2",day,day.minusDays(5).atStartOfDay());
        for (int daysAgo:List.of(30,20,10)) {
            addOutbound(day.minusDays(daysAgo), "valid-"+daysAgo, "{\"quantity\":100}");
        }
        addOutbound(day.minusDays(12),"malformed","invalid");
        addOutbound(day.minusDays(12),"string","{\"quantity\":\"999\"}");
        addOutbound(day,"partial-day","{\"quantity\":999}");
        addOrder(3,2,day.minusDays(1),20,day);
        addOrder(4,3,null,30,day);
        addOrder(5,5,day.plusDays(1),40,day);
        addOrder(6,2,day.plusDays(90),50,day);

        Map<String,Object> onTime=fixed.replenishmentPart(1L);
        assertEquals("OUTBOUND",onTime.get("demandSource"));
        assertQuantity(10,onTime,"dailyDemand");
        assertQuantity(300,onTime,"inTransitQuantity");
        assertQuantity(50,onTime,"uncertainInboundQuantity");
        assertQuantity(50,onTime,"laterInboundQuantity");
        assertQuantity(0,onTime,"recommendedQuantity");
        assertNull(onTime.get("firstShortageDate"));
        assertQuantity(300,dayRow(onTime,2),"inboundQuantity");
        assertQuantity(310,dayRow(onTime,2),"projectedQuantity");
        Map<String,Object> listed=firstItem(fixed.page("replenishment",1,1,"P-1",null));
        assertFalse(listed.containsKey("timeline"));
        for (String key:listed.keySet()) {
            if (listed.get(key) instanceof Number number) {
                assertEquals(0,new BigDecimal(number.toString()).compareTo(new BigDecimal(onTime.get(key).toString())),key);
            } else {
                assertEquals(listed.get(key),onTime.get(key),key);
            }
        }

        jdbc.update("UPDATE purchase_order SET expected_delivery_date=? WHERE id=1",day.plusDays(15));
        Map<String,Object> late=fixed.replenishmentPart(1L);
        assertQuantity(300,late,"inTransitQuantity");
        assertQuantity(120,late,"recommendedQuantity");
        assertEquals(day.plusDays(4),late.get("firstShortageDate"));
        assertQuantity(-10,dayRow(late,4),"projectedQuantity");
        assertQuantity(300,dayRow(late,15),"inboundQuantity");

        orders.updateOrderStatus(1L,4,"A");
        Map<String,Object> stored=fixed.replenishmentPart(1L);
        assertQuantity(330,stored,"currentQuantity");
        assertQuantity(0,stored,"inTransitQuantity");
        assertQuantity(0,stored,"recommendedQuantity");
        assertNull(stored.get("firstShortageDate"));
        assertQuantity(330,dayRow(stored,0),"projectedQuantity");
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->fixed.replenishmentPart(2L));
    }

    private void addOrder(long id,int status,java.time.LocalDate expected,int quantity,java.time.LocalDate day) {
        jdbc.update("INSERT INTO purchase_order(id,order_number,total_amount,status,expected_delivery_date,order_time) VALUES(?,?,?, ?,?,?)",
                id,"PO-"+id,quantity*2,status,expected,day.minusDays(1).atStartOfDay());
        jdbc.update("INSERT INTO order_detail(order_id,part_id,quantity,unit_price) VALUES(?,1,?,2.00)",id,quantity);
    }

    private void addOutbound(java.time.LocalDate date,String id,String payload) {
        jdbc.update("""
                INSERT INTO business_event(event_id,trace_id,event_type,aggregate_type,aggregate_id,source,summary,payload_json,occurred_at)
                VALUES(?,?,'INVENTORY_OUTBOUND','PART','1','inventory-service','fixture',?,?)
                """,id,"trace-"+id,payload,date.atTime(10,0));
    }

    @SuppressWarnings("unchecked")
    private static Map<String,Object> firstItem(Map<String,Object> report) {
        return ((List<Map<String,Object>>)report.get("items")).get(0);
    }

    @SuppressWarnings("unchecked")
    private static Map<String,Object> dayRow(Map<String,Object> report,int day) {
        return ((List<Map<String,Object>>)report.get("timeline")).get(day);
    }

    private static void assertQuantity(long expected,Map<String,Object> result,String name) {
        assertEquals(0,BigDecimal.valueOf(expected).compareTo(new BigDecimal(result.get(name).toString())),name);
    }
    @Test void inventoryWarningsMatchInboxAndPreserveSafetyStock() {
        jdbc.update("UPDATE part SET stock_warning_value=100 WHERE id IN (1,2)");
        jdbc.update("INSERT INTO inventory(part_id,current_quantity,safety_stock) VALUES(1,60,50),(2,100,100)");
        var warnings = inventory.getWarningListWithPart();
        assertEquals(1, warnings.size());
        var item = warnings.get(0);
        assertEquals(1L, item.getPartId());
        assertEquals(50, item.getSafetyStock());
        assertEquals(100, item.getWarningThreshold());
        assertEquals(40, item.getStockGap());
        var tasks = analytics.todos("shortage", 1, 10);
        assertEquals(1L, tasks.get("total"));
        var task = (Map<?, ?>) ((List<?>) tasks.get("items")).get(0);
        assertEquals(item.getStockGap(), ((Number) task.get("gap")).intValue());
        var stats = new com.chipsupply.controller.StatisticsController(
                orders, supplierMapper, partMapper, null, null, inventoryMapper).getInventoryStatistics().getData();
        assertEquals(Map.of("normal", 1L, "warning", 1L), stats.get("statusDistribution"));
        var check = new com.chipsupply.controller.InventoryController(inventory, null).checkInventory().getData();
        assertEquals(1L, check.get("warningItems"));
        assertEquals(1L, check.get("normalItems"));

        jdbc.update("UPDATE part SET deleted=1 WHERE id=1");
        jdbc.update("UPDATE part SET stock_warning_value=10 WHERE id=2");
        jdbc.update("UPDATE inventory SET current_quantity=0 WHERE part_id=2");
        var remaining = inventory.getWarningListWithPart();
        assertEquals(1, remaining.size());
        assertEquals(2L, remaining.get(0).getPartId());
        assertEquals(100, remaining.get(0).getStockGap());
        assertEquals(1L, inventoryMapper.stockSummary().zeroStock());
        assertEquals(1L, inventoryMapper.stockSummary().total());
        assertEquals(1L, analytics.todos("shortage", 1, 10).get("total"));
    }

    @Test void procurementInboxListsOnlyActionableItemsWithGlobalCounts() throws Exception {
        var day=java.time.LocalDate.now();
        addOrder(3,3,day.minusDays(2),10,day);
        addOrder(4,3,day,10,day);
        addOrder(5,3,day.plusDays(1),10,day);
        reconciliation.saveReceipt(5L,10,new BigDecimal("20.00"),"Receiver","A");
        reconciliation.saveInvoice(5L,"INV-5",10,new BigDecimal("25.00"),null);
        jdbc.update("INSERT INTO inventory(part_id,current_quantity,safety_stock) VALUES(1,5,8),(2,10,10)");
        var mvc=MockMvcBuilders.standaloneSetup(
                new com.chipsupply.controller.ProcurementAnalyticsController(analytics)).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/v2/control-tower/todos").param("size","1").param("page","2"))
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(jsonPath("$.data.counts.approval").value(2))
            .andExpect(jsonPath("$.data.counts.overdue").value(1))
            .andExpect(jsonPath("$.data.counts.shortage").value(1))
            .andExpect(jsonPath("$.data.counts.discrepancy").value(1))
            .andExpect(jsonPath("$.data.items.length()").value(1))
            .andExpect(jsonPath("$.data.items[0].orderId").value(2));
        // Count real statements on the transaction's own session, including native pagination.
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            Supplier<Long> selects = () -> jdbc.queryForObject("SHOW SESSION STATUS LIKE 'Com_select'",
                    (rs, row) -> rs.getLong(2));
            long start = selects.get();
            var full = analytics.todos("approval", 2, 1);
            long afterFull = selects.get();
            try {
                mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/v2/control-tower/todos").param("size","1").param("page","2")
                        .param("includeAllCounts","false"))
                    .andExpect(MockMvcResultMatchers.status().isOk())
                    .andExpect(jsonPath("$.data.total").value(2))
                    .andExpect(jsonPath("$.data.items[0].orderId").value(2))
                    .andExpect(jsonPath("$.data.counts.approval").value(2))
                    .andExpect(jsonPath("$.data.counts.overdue").doesNotExist());
            } catch (Exception e) {
                throw new AssertionError(e);
            }
            long afterPage = selects.get();
            assertEquals(2L, full.get("total"));
            System.out.printf("inbox queries: initial=%d paging=%d%n", afterFull-start, afterPage-afterFull);
            assertTrue(afterPage-afterFull <= 2 && afterPage-afterFull < afterFull-start);
        });
        for (String kind:List.of("overdue","shortage","discrepancy")) {
            var row=(Map<?,?>)((List<?>)analytics.todos(kind,1,10).get("items")).get(0);
            switch(kind) {
                case "shortage" -> assertEquals(5,((Number)row.get("gap")).intValue());
                case "overdue" -> assertEquals(3,((Number)row.get("orderId")).intValue());
                case "discrepancy" -> assertFalse(((List<?>)row.get("differences")).isEmpty());
            }
        }
        jdbc.update("UPDATE purchase_order SET status=2 WHERE id=1");
        assertEquals(1L,analytics.todos("approval",1,10).get("total"));
    }

    @Test void reconciliationPageUsesGlobalSummaryAndOrderOnlyRecheck() {
        reconciliation.saveReceipt(1L,10,new BigDecimal("20.00"),"Receiver","A");
        reconciliation.saveInvoice(1L,"INVOICE-1",10,new BigDecimal("21.00"),null);
        Map<String,Object> first=analytics.page("reconciliation",1,1,null,null);
        Map<String,Object> second=analytics.page("reconciliation",2,1,null,null);
        assertEquals(first.get("summary"),second.get("summary"));
        assertEquals("MATCHED",analytics.reconcileOne(1L).get("matchStatus"));
        assertEquals("WAITING",analytics.reconcileOne(2L).get("matchStatus"));
    }
    @Test void fixedClockDefaultDemandAndStableTieBreakers() {
        jdbc.update("INSERT INTO inventory(part_id,current_quantity,safety_stock) VALUES(1,100,30),(2,100,30)");
        var fixed=new ProcurementAnalyticsService(jdbc,java.time.Clock.fixed(java.time.Instant.parse("2020-01-01T00:00:00Z"),java.time.ZoneOffset.UTC));
        // Future order history is deliberately excluded from this no-completed-history fixture.
        var first=fixed.page("replenishment",1,1,null,null);var second=fixed.page("replenishment",2,1,null,null);
        var a=((List<Map<String,Object>>)first.get("items")).get(0);var b=((List<Map<String,Object>>)second.get("items")).get(0);
        assertEquals(1L,((Number)a.get("partId")).longValue());assertEquals(2L,((Number)b.get("partId")).longValue());
        assertEquals(1.0,((Number)a.get("dailyDemand")).doubleValue());assertTrue(a.get("demandBasis").toString().contains("默认需求"));
        assertEquals(java.time.LocalDateTime.of(2020,1,1,0,0),first.get("generatedAt"));
    }

    @SuppressWarnings("unchecked")
    @Test void receiptsAndOutboundTrackEachLocationAndRetainTheMaterialTotal() {
        jdbc.update("UPDATE purchase_order SET status=3 WHERE id=1");
        long lineId = receiptDetailId(1, 1);
        jdbc.update("UPDATE order_detail SET quantity=500 WHERE id=?", lineId);
        jdbc.update("UPDATE purchase_order SET total_amount=1000 WHERE id=1");
        var first = new GoodsReceiptBatchService.ReceiptRequest("GR-AT-A", "Receiver", "A",
                List.of(receiptLine(lineId, 200)));
        var second = new GoodsReceiptBatchService.ReceiptRequest("GR-AT-B", "Receiver", "B",
                List.of(receiptLine(lineId, 300)));
        receiptBatches.receive(1L, first);
        receiptBatches.receive(1L, second);

        assertThrows(DocumentConflictException.class, () -> inventory.outbound(1L, 50));
        assertFalse(inventory.outbound(1L, 201, "A"));
        assertTrue(inventory.outbound(1L, 50, "A"));
        assertEquals(List.of(new com.chipsupply.dto.InventoryWithPart.LocationBalance("A", 150),
                             new com.chipsupply.dto.InventoryWithPart.LocationBalance("B", 300)), inventory.locations(1L));
        assertQuantity(450, analytics.replenishmentPart(1L), "currentQuantity");
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM business_event
                WHERE event_type='INVENTORY_OUTBOUND' AND JSON_UNQUOTE(JSON_EXTRACT(payload_json,'$.warehouseLocation'))='A'
                """, Integer.class));
    }

    @Test void olderStockUsesAnUnverifiedLocationUntilItIsCounted() {
        jdbc.update("INSERT INTO inventory(part_id,current_quantity,warehouse_location) VALUES(1,30,'Old label')");
        var carried = new com.chipsupply.dto.InventoryWithPart.LocationBalance("待核实库位", 30);
        assertEquals(List.of(carried), inventory.locations(1L));
        assertTrue(inventory.inbound(1L, 20, "B"));
        assertTrue(inventory.locations(1L).contains(carried));
        assertTrue(inventory.outbound(1L, 10, "待核实库位"));
        assertEquals(40, inventory.locations(1L).stream().mapToInt(
                com.chipsupply.dto.InventoryWithPart.LocationBalance::quantity).sum());
        assertQuantity(40, analytics.replenishmentPart(1L), "currentQuantity");
    }

    @Test void partialReceiptMovesOnlyReceivedUnitsFromTransitIntoStock() {
        jdbc.update("UPDATE purchase_order SET status=3,total_amount=1000,expected_delivery_date=?,order_time=? WHERE id=1",
                java.time.LocalDate.now().plusDays(2), java.time.LocalDateTime.now().minusDays(1));
        jdbc.update("UPDATE order_detail SET quantity=500 WHERE order_id=1");
        jdbc.update("INSERT INTO inventory(part_id,current_quantity,safety_stock) VALUES(1,30,5)");
        long detailId = receiptDetailId(1, 1);
        reconciliation.saveInvoice(1L, "INV-PARTIAL", 500, new BigDecimal("1000.00"), null);
        Map<String, Object> before = analytics.replenishmentPart(1L);
        assertQuantity(30, before, "currentQuantity");
        assertQuantity(500, before, "inTransitQuantity");

        var first = postReceiptBatch("GR-BATCH-1", receiptLine(detailId, 200));
        assertFalse(first.replayed());
        assertEquals(3, first.orderStatus());
        assertEquals(300, first.remainingQuantity());
        Map<String, Object> afterFirst = analytics.replenishmentPart(1L);
        assertQuantity(230, afterFirst, "currentQuantity");
        assertQuantity(300, afterFirst, "inTransitQuantity");
        assertQuantity(300, dayRow(afterFirst, 2), "inboundQuantity");
        Map<String, Object> progress = receiptBatches.get(1L);
        assertEquals(false, progress.get("legacyReceipt"));
        Map<String, Object> line = ((List<Map<String, Object>>) progress.get("lines")).get(0);
        assertQuantity(detailId, line, "orderDetailId");
        assertQuantity(200, line, "receivedQuantity");
        assertQuantity(300, line, "remainingQuantity");
        Map<String, Object> batch = ((List<Map<String, Object>>) progress.get("batches")).get(0);
        assertEquals("GR-BATCH-1", batch.get("receiptNumber"));
        assertQuantity(200, batch, "quantity");
        Map<String, Object> partialMatch = analytics.reconcileOne(1L);
        assertEquals("WAITING", partialMatch.get("matchStatus"));
        assertQuantity(200, partialMatch, "receivedQuantity");
        assertEquals(0, new BigDecimal("400.00").compareTo(new BigDecimal(partialMatch.get("receivedAmount").toString())));

        int events = count("business_event");
        var replay = postReceiptBatch("GR-BATCH-1", receiptLine(detailId, 200));
        assertTrue(replay.replayed());
        assertEquals(events, count("business_event"));
        assertThrows(DocumentConflictException.class, () -> postReceiptBatch("GR-BATCH-1", receiptLine(detailId, 199)));
        assertThrows(DocumentConflictException.class, () -> postReceiptBatch("GR-EXCESS", receiptLine(detailId, 301)));
        assertThrows(DocumentConflictException.class, () -> orders.updateOrderStatus(1L, 4, "A"));
        assertThrows(DocumentConflictException.class, () -> reconciliation.saveReceipt(1L, 500, new BigDecimal("1000.00"), "Receiver", "A"));
        assertQuantity(230, analytics.replenishmentPart(1L), "currentQuantity");
        assertEquals(1, count("goods_receipt_batch"));

        var finalBatch = postReceiptBatch("GR-BATCH-2", receiptLine(detailId, 300));
        assertEquals(4, finalBatch.orderStatus());
        assertEquals(0, finalBatch.remainingQuantity());
        Map<String, Object> afterFinal = analytics.replenishmentPart(1L);
        assertQuantity(530, afterFinal, "currentQuantity");
        assertQuantity(0, afterFinal, "inTransitQuantity");
        Map<String, Object> matched = analytics.reconcileOne(1L);
        assertEquals("MATCHED", matched.get("matchStatus"));
        assertQuantity(500, matched, "receivedQuantity");
        assertEquals(0, new BigDecimal("1000.00").compareTo(new BigDecimal(matched.get("receivedAmount").toString())));
        assertEquals(2, count("goods_receipt_batch"));
        assertEquals(1, count("goods_receipt"));
        assertTrue(postReceiptBatch("GR-BATCH-2", receiptLine(detailId, 300)).replayed());
        assertQuantity(530, analytics.replenishmentPart(1L), "currentQuantity");
    }

    @Test void postedOrdersCannotBeDeletedThroughOrderApi() throws Exception {
        jdbc.update("UPDATE purchase_order SET status=3 WHERE id IN (1,2)");
        assertEquals(5, postReceiptBatch("GR-DELETE-GUARD", receiptLine(receiptDetailId(1, 1), 5)).remainingQuantity());
        reconciliation.saveReceipt(2L, 10, new BigDecimal("20.00"), "Receiver", "A");
        assertTrue(orders.updateOrderStatus(2L, 4, "A"));
        reconciliation.saveInvoice(2L, "INV-DELETE-GUARD", 10, new BigDecimal("20.00"), null);

        var controller = new PurchaseOrderController(orders, detailMapper, partMapper,
                mock(AgentOrderPolicy.class), mock(OrderIdempotencyService.class));
        var mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        mvc.perform(delete("/api/orders/delete/{id}", 2L))
                .andExpect(MockMvcResultMatchers.status().isConflict())
                .andExpect(jsonPath("$.data.reason").value("RECEIPT_ALREADY_POSTED"));
        mvc.perform(delete("/api/orders/delete/{id}", 1L))
                .andExpect(MockMvcResultMatchers.status().isConflict())
                .andExpect(jsonPath("$.data.reason").value("RECEIPT_BATCH_ACTIVE"));

        assertEquals(15, jdbc.queryForObject("SELECT current_quantity FROM inventory WHERE part_id=1", Integer.class));
        Map<String, Object> partial = analytics.reconcileOne(1L);
        assertQuantity(5, partial, "receivedQuantity");
        assertEquals("WAITING", partial.get("matchStatus"));
        Map<String, Object> legacy = analytics.reconcileOne(2L);
        assertQuantity(10, legacy, "receivedQuantity");
        assertEquals("MATCHED", legacy.get("matchStatus"));

        jdbc.update("INSERT INTO purchase_order(id,order_number,total_amount,status) VALUES(3,'PO-3',20.00,1)");
        mvc.perform(delete("/api/orders/delete/{id}", 3L))
                .andExpect(MockMvcResultMatchers.status().isOk());
        assertNull(orders.getById(3L));
    }

    @Test void legacyReceiptCannotBeConvertedIntoBatchAfterRecording() {
        jdbc.update("UPDATE purchase_order SET status=3 WHERE id=1");
        reconciliation.saveReceipt(1L, 10, new BigDecimal("20.00"), "Receiver", "A");
        assertEquals(true, receiptBatches.get(1L).get("legacyReceipt"));
        assertThrows(DocumentConflictException.class,
                () -> postReceiptBatch("GR-LEGACY-DUPLICATE", receiptLine(receiptDetailId(1, 1), 5)));
        assertEquals(0, count("inventory"));
        assertEquals(0, count("goods_receipt_batch"));
        assertThrows(BusinessException.class, () -> orders.updateOrderStatus(1L, 4, "   "));
        assertEquals(0, count("inventory"));
        assertTrue(orders.updateOrderStatus(1L, 4, "A"));
        assertEquals(10, jdbc.queryForObject("SELECT current_quantity FROM inventory WHERE part_id=1", Integer.class));
        assertEquals("A", jdbc.queryForObject(
                "SELECT warehouse_location FROM inventory_location WHERE part_id=1", String.class));
    }

    @Test void failureInSecondBatchLineRollsBackReceiptStockAndEvents() {
        jdbc.update("UPDATE purchase_order SET status=3,total_amount=40.00 WHERE id=1");
        jdbc.update("INSERT INTO order_detail(order_id,part_id,quantity,unit_price) VALUES(1,2,10,2.00)");
        var first = receiptLine(receiptDetailId(1, 1), 5);
        var second = receiptLine(receiptDetailId(1, 2), 5);
        failSecondPart.set(true);
        assertThrows(IllegalStateException.class, () -> postReceiptBatch("GR-ATOMIC", first, second));
        assertEquals(3, status());
        for (String table : List.of("goods_receipt_batch_line", "goods_receipt_batch", "goods_receipt",
                "inventory", "business_event", "outbox_event")) {
            assertEquals(0, count(table), table);
        }
        failSecondPart.set(false);
        assertEquals(10, postReceiptBatch("GR-ATOMIC", first, second).remainingQuantity());
        assertEquals(2, count("inventory"));
        assertEquals(1, count("goods_receipt_batch"));
    }

    @Test void concurrentReceiptReplaysCannotPostStockTwice() throws Exception {
        jdbc.update("UPDATE purchase_order SET status=3 WHERE id=1");
        var line = receiptLine(receiptDetailId(1, 1), 5);
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            Callable<GoodsReceiptBatchService.BatchResult> submit = () -> {
                await(start);
                return postReceiptBatch("GR-CONCURRENT", line);
            };
            var first = pool.submit(submit);
            var second = pool.submit(submit);
            start.countDown();
            assertNotEquals(first.get(10, TimeUnit.SECONDS).replayed(), second.get(10, TimeUnit.SECONDS).replayed());
            assertEquals(1, count("goods_receipt_batch"));
            assertEquals(5, jdbc.queryForObject("SELECT current_quantity FROM inventory WHERE part_id=1", Integer.class));
        } finally {
            start.countDown();
            pool.shutdownNow();
        }
    }

    private long receiptDetailId(long orderId, long partId) {
        return jdbc.queryForObject("SELECT id FROM order_detail WHERE order_id=? AND part_id=?", Long.class, orderId, partId);
    }

    private GoodsReceiptBatchService.ReceiptLine receiptLine(long orderDetailId, int quantity) {
        return new GoodsReceiptBatchService.ReceiptLine(orderDetailId, quantity);
    }

    private GoodsReceiptBatchService.BatchResult postReceiptBatch(String receiptNumber, GoodsReceiptBatchService.ReceiptLine... lines) {
        return receiptBatches.receive(1L, new GoodsReceiptBatchService.ReceiptRequest(receiptNumber, "Receiver", "A", List.of(lines)));
    }

    static void await(CountDownLatch latch) { try { if(!latch.await(5,TimeUnit.SECONDS)) throw new IllegalStateException("test barrier timed out"); } catch(InterruptedException e){Thread.currentThread().interrupt();throw new RuntimeException(e);} }
}
