package com.chipsupply;

import com.chipsupply.common.exception.BusinessException;
import com.chipsupply.common.exception.DocumentConflictException;
import com.chipsupply.dto.OrderQuote;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.chipsupply.entity.*;
import com.chipsupply.controller.PurchaseOrderController;
import com.chipsupply.security.AgentOrderPolicy;
import com.chipsupply.security.AuthenticatedUser;
import java.nio.file.Path;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.chipsupply.service.OrderIdempotencyService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringJUnitConfig(OrderRecoveryMysqlTest.Config.class)
@EnabledIfEnvironmentVariable(named="CHIP_TEST_DB_URL", matches=".*chip_reliability_test_[0-9a-f]{12}.*")
class OrderRecoveryMysqlTest {
    @Configuration
    @Import({DocumentConsistencyMysqlTest.Config.class, OrderIdempotencyService.class,
             PurchaseOrderController.class, AgentOrderPolicy.class})
    static class Config {
        @Bean SimpleMeterRegistry registry() { return new SimpleMeterRegistry(); }
    }

    @Autowired OrderIdempotencyService service;
    @Autowired PurchaseOrderController controller;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired PlatformTransactionManager transactions;
    final String key = "order:" + UUID.randomUUID();
    final String number = "PO-" + UUID.randomUUID();
    long part;
    long user;

    @BeforeEach void setup() {
        jdbc.update("INSERT INTO part(part_code,name,purchase_price,min_order_quantity) VALUES(?,?,2,1)", number,number);
        part = jdbc.queryForObject("SELECT id FROM part WHERE part_code=?",Long.class,number);
        jdbc.update("INSERT INTO user(username,password) VALUES(?,UUID())",number);
        user = jdbc.queryForObject("SELECT id FROM user WHERE username=?",Long.class,number);
    }
    PurchaseOrderWithDetails draft() {
        var o = new PurchaseOrderWithDetails();
        o.setOrderNumber(number);
        o.setCreatedBy(user);
        var item = new OrderDetailWithPart();
        item.setPartId(part);
        item.setQuantity(10);
        item.setUnitPrice(new BigDecimal("2.00"));
        o.setOrderDetail(List.of(item));
        return o;
    }
    void interrupted() throws Exception {
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(draft())));
        jdbc.update("""
                INSERT INTO api_idempotency(idempotency_key,request_hash,status,resource_type,expires_at)
                VALUES(?,?,'PROCESSING','PURCHASE_ORDER',NOW()+INTERVAL 1 DAY)
                """, key, hash);
    }
    void expire() {
        jdbc.update("UPDATE api_idempotency SET updated_at=NOW()-INTERVAL 3 MINUTE WHERE idempotency_key=?",key);
    }
    private PurchaseOrderWithDetails approved(long expiresAt) {
        jdbc.update("INSERT INTO supplier(supplier_code,name,credit_rating,status) VALUES(?,?,'A',1)", number, number);
        Long supplier = jdbc.queryForObject("SELECT id FROM supplier WHERE supplier_code=?", Long.class, number);
        jdbc.update("UPDATE part SET supplier_id=?,lead_time_days=7,model=?,package_type='QFN' WHERE id=?",
                supplier, number, part);
        jdbc.update("INSERT INTO inventory(part_id,current_quantity) VALUES(?,0)", part);
        var order = draft();
        order.setCreatedBy(null);
        order.setQuote(new OrderQuote(part, number, number, number, null, null, "QFN",
                null, null, "片", supplier, number, "A", 1, 7, 10, new BigDecimal("2.00"), expiresAt,
                jdbc.queryForObject("SELECT quote_revision FROM part WHERE id=?", Long.class, part),
                jdbc.queryForObject("SELECT quote_revision FROM supplier WHERE id=?", Long.class, supplier),
                "DEC-" + String.format("%016X", part), new BigDecimal("32.00"), null));
        return order;
    }

    @Test void agentQuoteUsesCurrentPriceEvenAfterAnEarlierConsistentRead() {
        var order = approved(System.currentTimeMillis() + 60_000);
        var account = new AuthenticatedUser(user, number, "AGENT", "contract");
        var conflict = assertThrows(DocumentConflictException.class, () ->
                new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                    assertEquals(new BigDecimal("2.00"), jdbc.queryForObject(
                            "SELECT purchase_price FROM part WHERE id=?", BigDecimal.class, part));
                    // A second connection commits after the first transaction has a repeatable-read snapshot.
                    CompletableFuture.runAsync(() -> jdbc.update(
                            "UPDATE part SET purchase_price=1.99 WHERE id=?", part)).orTimeout(5, TimeUnit.SECONDS).join();
                    controller.create(order, key, null, new MockHttpServletResponse(), account);
                }));
        assertEquals("QUOTE_CHANGED", conflict.getReason());
        assertEquals("ABSENT", service.lookup(key).status());
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM purchase_order WHERE order_number=?", Integer.class, number));
    }

    @Test void amendmentCannotRaiseOriginalBudgetOrChangeTheOrderTwice() throws Exception {
        var agent = new AuthenticatedUser(user, number, "AGENT", "contract");
        var original = approved(System.currentTimeMillis() + 60_000);
        var first = original.getQuote();
        var id = controller.create(original, key, null, new MockHttpServletResponse(), agent).getData().getId();
        var changed = draft();
        changed.setOrderRevision(controller.getById(id).getData().getOrderRevision());
        changed.setOrderNumber(null);
        changed.setCreatedBy(null);
        changed.getOrderDetail().get(0).setQuantity(20);
        assertThrows(DocumentConflictException.class, () ->
                controller.update(id, changed, null, new MockHttpServletResponse(), agent));

        String decision = "DEC-" + UUID.randomUUID().toString().substring(0, 20);
        String updateKey = "agent-update:" + decision;
        var quote = mapper.valueToTree(first).deepCopy();
        var patch = (com.fasterxml.jackson.databind.node.ObjectNode) quote;
        patch.put("decisionId", decision).put("originalDecisionId", first.decisionId())
                .put("quantity", 20).put("budget", 100);
        changed.setQuote(mapper.treeToValue(patch, OrderQuote.class));
        var conflict = assertThrows(DocumentConflictException.class, () ->
                controller.update(id, changed, updateKey, new MockHttpServletResponse(), agent));
        assertEquals("ORIGINAL_BUDGET_EXCEEDED", conflict.getReason());
        assertEquals("ABSENT", service.lookup(updateKey).status());
        assertEquals(10, jdbc.queryForObject("SELECT quantity FROM order_detail WHERE order_id=?", Integer.class, id));

        patch.put("quantity", 16);
        changed.getOrderDetail().get(0).setQuantity(16);
        changed.setQuote(mapper.treeToValue(patch, OrderQuote.class));
        byte[] request = mapper.writeValueAsBytes(changed);
        for (boolean replayed : List.of(false, true)) {
            var response = new MockHttpServletResponse();
            var result = controller.update(id, mapper.readValue(request, PurchaseOrderWithDetails.class),
                    updateKey, response, agent).getData();
            assertEquals(Boolean.toString(replayed), response.getHeader("Idempotency-Replayed"));
            assertEquals(id, result.getId());
            assertEquals(new BigDecimal("32.00"), result.getTotalAmount());
        }
        assertEquals(16, jdbc.queryForObject("SELECT quantity FROM order_detail WHERE order_id=?", Integer.class, id));
    }

    @Test void olderApprovalCannotReplaceAnEditEvenWhenTheValueIsRestored() {
        var agent = new AuthenticatedUser(user, number, "AGENT", "contract");
        var id = controller.create(approved(System.currentTimeMillis() + 60_000), key, null,
                new MockHttpServletResponse(), agent).getData().getId();
        var revision = controller.getById(id).getData().getOrderRevision();
        assertNotNull(revision);
        var edit = new PurchaseOrderWithDetails();
        edit.setRemark("delayed");
        assertEquals("ORDER_REVISION_CONFLICT", assertThrows(DocumentConflictException.class, () ->
                controller.update(id, edit, null, new MockHttpServletResponse(), agent)).getReason());
        edit.setOrderRevision(revision);
        jdbc.update("UPDATE purchase_order SET order_number=? WHERE id=?", number + "-1", id);
        jdbc.update("UPDATE purchase_order SET order_number=? WHERE id=?", number, id);
        assertEquals("ORDER_REVISION_CONFLICT", assertThrows(DocumentConflictException.class, () ->
                controller.update(id, edit, null, new MockHttpServletResponse(), agent)).getReason());
        var current = controller.getById(id).getData();
        assertNull(current.getRemark());
        assertTrue(current.getOrderRevision() > revision);
    }

    @Test void agentCannotCreateWithoutAnUnexpiredQuoteEvenWithoutAKey() {
        var account = new AuthenticatedUser(user, number, "AGENT", "contract");
        var order = approved(System.currentTimeMillis() - 1000);
        var expired = assertThrows(DocumentConflictException.class, () ->
                controller.create(order, null, null, new MockHttpServletResponse(), account));
        assertEquals("QUOTE_EXPIRED", expired.getReason());
        var missing = draft();
        missing.setCreatedBy(null);
        assertThrows(DocumentConflictException.class, () ->
                controller.create(missing, key, null, new MockHttpServletResponse(), account));
        assertEquals("ABSENT", service.lookup(key).status());
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM purchase_order WHERE order_number=?", Integer.class, number));
    }

    @Test void declaredAgentApiReplaysAndLooksUpOnePersistedOrder() throws Exception {
        var operations = mapper.readTree(Path.of("contracts/platform.json").toFile())
                .at("/provides/orders.http/operations");
        List<String> paths = Arrays.asList(mapper.treeToValue(operations, String[].class));
        String createPath = paths.stream().filter(p -> p.startsWith("POST ")).findFirst().orElseThrow().substring(5);
        String lookupPath = paths.stream().filter(p -> p.startsWith("GET ")).findFirst().orElseThrow().substring(4);
        var mvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();
        var account = new AuthenticatedUser(user, number, "AGENT", "contract");
        var order = approved(System.currentTimeMillis() + 60_000);
        String payload = mapper.writeValueAsString(order);
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(account, null, List.of()));
        SecurityContextHolder.setContext(context);
        try {
            mvc.perform(get(lookupPath, key)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("ABSENT"));
            for (boolean replayed : List.of(false, true)) {
                if (replayed) jdbc.update("UPDATE part SET purchase_price=3 WHERE id=?", part);
                mvc.perform(post(createPath).contentType(MediaType.APPLICATION_JSON)
                                .header("Idempotency-Key", key).content(payload))
                        .andExpect(status().isOk())
                        .andExpect(header().string("Idempotency-Replayed", Boolean.toString(replayed)))
                        .andExpect(jsonPath("$.data.orderNumber").value(number))
                        .andExpect(jsonPath("$.data.totalAmount").value(20.0));
            }
            Long id = jdbc.queryForObject("SELECT id FROM purchase_order WHERE order_number=?", Long.class, number);
            mvc.perform(get(lookupPath, key)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("COMPLETED"))
                    .andExpect(jsonPath("$.data.order.id").value(id.intValue()))
                    .andExpect(jsonPath("$.data.order.orderNumber").value(number));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
    @Test void interruptedReservationCanOnlyBeRecoveredOnce() throws Exception {
        interrupted();
        assertEquals("PROCESSING", service.lookup(key).status());
        assertThrows(BusinessException.class, () -> service.create(key,draft()));
        expire();
        var pool = Executors.newFixedThreadPool(2);
        var barrier = new CyclicBarrier(2);
        try {
            Callable<OrderIdempotencyService.Outcome> task = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                return service.create(key,draft());
            };
            var a = pool.submit(task);
            var b = pool.submit(task);
            var first = a.get(10, TimeUnit.SECONDS);
            var second = b.get(10, TimeUnit.SECONDS);
            assertNotEquals(first.replayed(),second.replayed());
            assertEquals(first.order().getId(),second.order().getId());
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order WHERE order_number=?",Integer.class,number));
            assertEquals(first.order().getId(),service.lookup(key).order().getId());
        } finally { pool.shutdownNow(); }
    }
    @Test void matchingCommittedOrderIsReconciledButChangedContentIsRejected() throws Exception {
        interrupted();
        expire();
        var existing = service.create(null,draft()).order();
        var changed = draft();
        changed.setRemark("new");
        assertThrows(BusinessException.class, () -> service.create(key,changed));
        jdbc.update("UPDATE order_detail SET quantity=8 WHERE order_id=?",existing.getId());
        assertThrows(BusinessException.class, () -> service.create(key,draft()));
        jdbc.update("UPDATE order_detail SET quantity=10 WHERE order_id=?",existing.getId());
        assertEquals(existing.getId(),service.create(key,draft()).order().getId());
        assertEquals("COMPLETED",service.lookup(key).status());
    }
    @Test void failedCreationLeavesNoReservation() {
        var invalid = draft();
        invalid.getOrderDetail().get(0).setQuantity(0);
        assertThrows(BusinessException.class, () -> service.create(key,invalid));
        assertEquals("ABSENT",service.lookup(key).status());
        assertFalse(service.create(key,draft()).replayed());
    }
}
