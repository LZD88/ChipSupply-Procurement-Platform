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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes=DocumentConflictApiTest.App.class) @AutoConfigureMockMvc
class DocumentConflictApiTest {
    @Configuration @EnableAutoConfiguration(exclude={DataSourceAutoConfiguration.class,UserDetailsServiceAutoConfiguration.class})
    @Import({SecurityConfig.class,JwtAuthenticationFilter.class,ProcurementControlController.class,com.chipsupply.controller.ProcurementAnalyticsController.class,GlobalExceptionHandler.class})
    static class App {}
    @Autowired MockMvc mvc;
    @MockBean JwtService jwt;
    @MockBean UserMapper users;
    @MockBean ReconciliationService reconciliation;
    @MockBean BusinessEventService events;
    @MockBean ProcurementAnalyticsService analytics;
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
        login("AGENT");when(analytics.page("replenishment",1,20,null,null)).thenReturn(java.util.Map.of("items",java.util.List.of(),"total",0));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v2/intelligence/replenishment").header("Authorization","Bearer test-session")).andExpect(status().isOk());
    }
}
