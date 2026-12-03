package com.chipsupply;

import com.chipsupply.common.exception.*;
import com.chipsupply.config.SecurityConfig;
import com.chipsupply.controller.ProcurementControlController;
import com.chipsupply.entity.User;
import com.chipsupply.mapper.UserMapper;
import com.chipsupply.security.*;
import com.chipsupply.service.*;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.*;
import org.springframework.test.web.servlet.MockMvc;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes=DocumentConflictApiTest.App.class) @AutoConfigureMockMvc
class DocumentConflictApiTest {
    @Configuration @EnableAutoConfiguration(exclude={DataSourceAutoConfiguration.class,UserDetailsServiceAutoConfiguration.class})
    @Import({SecurityConfig.class,JwtAuthenticationFilter.class,ProcurementControlController.class,com.chipsupply.controller.ProcurementAnalyticsController.class,com.chipsupply.controller.ProcurementRecoveryController.class,GlobalExceptionHandler.class})
    static class App {}
    @Autowired MockMvc mvc;
    @MockBean JwtService jwt;
    @MockBean UserMapper users;
    @MockBean ReconciliationService reconciliation;
    @MockBean GoodsReceiptBatchService receiptBatches;
    @MockBean BusinessEventService events;
    @MockBean ProcurementAnalyticsService analytics;
    @MockBean ProcurementIssueService issues;
    @MockBean OutboxDeliveryService delivery;
    void login(String role) {
        Claims claims=mock(Claims.class);when(claims.getSubject()).thenReturn("fixture");when(jwt.parse("test-session")).thenReturn(claims);
        User user=new User();user.setId(1L);user.setUsername("fixture");user.setRole(role);user.setStatus(1);
        when(users.selectOne(any())).thenReturn(user);
    }
    @Test void assistantCannotWriteReceiptOrInvoice() throws Exception {
        login("AGENT");
        for(String operation: new String[]{"receipt","invoice"}) mvc.perform(post("/api/control-tower/reconciliation/1/"+operation)
            .header("Authorization","Bearer test-session").contentType("application/json").content("{}"))
            .andExpect(status().isForbidden());
        verifyNoInteractions(reconciliation);
    }
    @Test void onlyWarehouseOrAdminCanPostReceiptBatches() throws Exception {
        String path = "/api/control-tower/reconciliation/1/receipt-batches";
        String body = """
                {"receiptNumber":"GR-API-1","receiver":"Fixture","location":"A","lines":[{"orderDetailId":1,"quantity":200}]}
                """;
        mvc.perform(post(path).contentType("application/json").content(body)).andExpect(status().isUnauthorized());
        for (String role : new String[]{"AGENT", "PURCHASE", "AUDITOR"}) {
            login(role);
            mvc.perform(post(path).header("Authorization", "Bearer test-session").contentType("application/json").content(body))
                    .andExpect(status().isForbidden());
        }
        login("AGENT");
        mvc.perform(get(path).header("Authorization", "Bearer test-session")).andExpect(status().isForbidden());
        verifyNoInteractions(receiptBatches);

        when(receiptBatches.get(1L)).thenReturn(java.util.Map.of("orderId", 1, "orderStatus", 3));
        login("AUDITOR");
        mvc.perform(get(path).header("Authorization", "Bearer test-session")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.orderId").value(1));
        when(receiptBatches.receive(eq(1L), any(GoodsReceiptBatchService.ReceiptRequest.class)))
                .thenReturn(new GoodsReceiptBatchService.BatchResult("GR-API-1", 3, 300, false));
        login("WAREHOUSE");
        mvc.perform(post(path).header("Authorization", "Bearer test-session").contentType("application/json").content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.remainingQuantity").value(300))
                .andExpect(jsonPath("$.data.replayed").value(false));
    }
    @Test void receiptBatchScriptIsAvailableBeforeLogin() throws Exception {
        mvc.perform(get("/receipt-batches.js")).andExpect(status().isOk());
    }
    @Test void documentConflictIsStructuredAndReadable() throws Exception {
        login("PURCHASE");
        doThrow(new DocumentConflictException("INVOICE_NUMBER_CONFLICT","发票号码已被使用，请核对后重试。"))
            .when(reconciliation).saveInvoice(anyLong(),anyString(),anyInt(),any(),any());
        mvc.perform(post("/api/control-tower/reconciliation/1/invoice").header("Authorization","Bearer test-session")
            .contentType("application/json").content("{\"invoiceNumber\":\"INV-1\",\"quantity\":10,\"amount\":20,\"taxRate\":13}"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.data.reason").value("INVOICE_NUMBER_CONFLICT"));
    }
    @Test void analyticsRetainsAuthenticatedReadBoundary() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v2/intelligence/replenishment")).andExpect(status().isUnauthorized());
        var detail=org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v2/intelligence/replenishment/42");
        mvc.perform(detail).andExpect(status().isUnauthorized());
        login("AGENT");when(analytics.page("replenishment",1,20,null,null)).thenReturn(java.util.Map.of("items",java.util.List.of(),"total",0));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v2/intelligence/replenishment").header("Authorization","Bearer test-session")).andExpect(status().isOk());
        when(analytics.replenishmentPart(42L)).thenReturn(java.util.Map.of("partId",42,"calculationVersion","replenishment-net-v1"));
        mvc.perform(detail.header("Authorization","Bearer test-session")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.partId").value(42))
                .andExpect(jsonPath("$.data.calculationVersion").value("replenishment-net-v1"));
    }
    @Test void recoveryMutationsKeepExplicitHumanRoles() throws Exception {
        login("AGENT");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/control-tower/issues?kind=reconciliation").header("Authorization","Bearer test-session")).andExpect(status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/control-tower/issues/reconciliation/1").header("Authorization","Bearer test-session").contentType("application/json").content("{\"revision\":0,\"state\":\"OPEN\",\"note\":\"check\"}")).andExpect(status().isForbidden());
        login("AUDITOR");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/control-tower/outbox/1/retry").header("Authorization","Bearer test-session").contentType("application/json").content("{\"revision\":1}")).andExpect(status().isForbidden());
        login("PURCHASE");
        when(issues.save(anyString(),anyLong(),any(),anyString())).thenReturn(java.util.Map.of("revision",1));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/control-tower/issues/reconciliation/1").header("Authorization","Bearer test-session").contentType("application/json").content("{\"revision\":0,\"state\":\"OPEN\",\"note\":\"check\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.data.revision").value(1));
        verify(issues).save(eq("reconciliation"),eq(1L),any(),eq("fixture"));
    }
    @Test void manualVerifiedStateIsRejectedAndLegacyLimitHasMigrationLink() throws Exception {
        login("PURCHASE");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/control-tower/issues/reconciliation/1").header("Authorization","Bearer test-session").contentType("application/json").content("{\"revision\":0,\"state\":\"VERIFIED\",\"note\":\"check\"}")).andExpect(jsonPath("$.code").value(400));
        when(reconciliation.overview()).thenThrow(new LegacyAnalyticsLimitException("reconciliation",1000,1001));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/control-tower/reconciliation").header("Authorization","Bearer test-session")).andExpect(status().isConflict()).andExpect(header().string("Deprecation","true")).andExpect(jsonPath("$.data.successor").value("/api/v2/control-tower/reconciliation"));
    }
    @Test void outboxPagingKeepsDefaultsExplicitQueriesAndReadPermissions() throws Exception {
        var get=org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/control-tower/outbox");
        mvc.perform(get).andExpect(status().isUnauthorized());
        login("AGENT");mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/control-tower/outbox").header("Authorization","Bearer test-session")).andExpect(status().isForbidden());
        login("AUDITOR");when(delivery.overview(1,20,null)).thenReturn(java.util.Map.of("items",java.util.List.of(),"total",0,"hasMore",false));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/control-tower/outbox").header("Authorization","Bearer test-session")).andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(0));
        when(delivery.overview(6,50,"DEAD")).thenReturn(java.util.Map.of("items",java.util.List.of(),"total",251,"hasMore",true));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/control-tower/outbox?page=6&size=50&status=DEAD").header("Authorization","Bearer test-session")).andExpect(status().isOk()).andExpect(jsonPath("$.data.hasMore").value(true));
        verify(delivery).overview(6,50,"DEAD");
        when(delivery.overview(1,101,null)).thenThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,"invalid size"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/control-tower/outbox?size=101").header("Authorization","Bearer test-session")).andExpect(status().isUnprocessableEntity());
    }
}
