package com.chipsupply;

import com.chipsupply.audit.AuditAspect;
import com.chipsupply.audit.AuditService;
import com.chipsupply.audit.Auditable;
import com.chipsupply.common.Result;
import com.chipsupply.config.MyBatisPlusConfig;
import com.chipsupply.security.AuthenticatedUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import javax.sql.DataSource;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringJUnitConfig(AuditAtomicityMysqlTest.Config.class)
@EnabledIfEnvironmentVariable(named = "CHIP_TEST_DB_URL", matches = ".*chip_reliability_test_[0-9a-f]{12}.*")
class AuditAtomicityMysqlTest {
    @Configuration
    @EnableAspectJAutoProxy(proxyTargetClass = true)
    @EnableTransactionManagement
    @MapperScan("com.chipsupply.mapper")
    @Import({MyBatisPlusConfig.class, AuditAspect.class, AuditService.class, FixtureService.class})
    static class Config {
        @Bean DataSource dataSource() {
            return new DriverManagerDataSource(System.getenv("CHIP_TEST_DB_URL"),
                    System.getenv("CHIP_TEST_DB_USER"), System.getenv("CHIP_TEST_DB_PASSWORD"));
        }

        @Bean PlatformTransactionManager transactionManager(DataSource dataSource) {
            return new DataSourceTransactionManager(dataSource);
        }

        @Bean JdbcTemplate jdbc(DataSource source) { return new JdbcTemplate(source); }
    }

    @Service
    static class FixtureService {
        private final JdbcTemplate jdbc;

        FixtureService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

        @Auditable(action = "ORDER_STATUS_TRANSITION", resourceType = "PURCHASE_ORDER")
        public Result<Void> changeStatus() {
            jdbc.update("UPDATE purchase_order SET status=2 WHERE id=1");
            return Result.success();
        }

        @Auditable(action = "ORDER_STATUS_TRANSITION", resourceType = "PURCHASE_ORDER")
        public void failAfterWrite() {
            jdbc.update("UPDATE purchase_order SET status=2 WHERE id=1");
            throw new IllegalStateException("order rejected");
        }
    }

    @Autowired FixtureService fixture;
    @Autowired JdbcTemplate jdbc;
    private final String requestId = UUID.randomUUID().toString();

    @BeforeEach
    void setUp() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/fixture");
        request.addHeader("X-Request-Id", requestId);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        jdbc.update("INSERT INTO purchase_order(id,order_number,total_amount,status) "
                + "VALUES(1,'PO-AUDIT',10.00,1) ON DUPLICATE KEY UPDATE status=1,total_amount=10.00");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    private void useMissingActor() {
        // Exercise the real audit_log foreign key in the disposable schema.
        AuthenticatedUser missing = new AuthenticatedUser(-1L, "missing", "BUYER", "fixture");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(missing, null));
    }

    @Test
    void auditFailureRollsBackTheBusinessWrite() {
        useMissingActor();
        assertThrows(DataIntegrityViolationException.class, fixture::changeStatus);
        assertEquals(1, jdbc.queryForObject("SELECT status FROM purchase_order WHERE id=1", Integer.class));
    }

    @Test
    void failedOperationIsRecordedDespiteRollback() {
        assertThrows(IllegalStateException.class, fixture::failAfterWrite);
        assertEquals(1, jdbc.queryForObject("SELECT status FROM purchase_order WHERE id=1", Integer.class));
        assertEquals("FAILURE", jdbc.queryForObject(
                "SELECT result FROM audit_log WHERE request_id=?", String.class, requestId));
    }

    @Test
    void secondaryAuditFailureDoesNotReplaceBusinessError() {
        useMissingActor();
        IllegalStateException error = assertThrows(IllegalStateException.class, fixture::failAfterWrite);
        assertEquals("order rejected", error.getMessage());
        assertEquals(1, error.getSuppressed().length);
    }

    @Test
    void successfulAuditAndBusinessWriteCommitTogether() {
        assertEquals(200, fixture.changeStatus().getCode());
        assertEquals(2, jdbc.queryForObject("SELECT status FROM purchase_order WHERE id=1", Integer.class));
        assertEquals("SUCCESS", jdbc.queryForObject(
                "SELECT result FROM audit_log WHERE request_id=?", String.class, requestId));
    }
}
