package com.chipsupply;

import com.chipsupply.common.exception.GlobalExceptionHandler;
import com.chipsupply.config.MyBatisPlusConfig;
import com.chipsupply.config.SecurityConfig;
import com.chipsupply.controller.QuoteCandidateController;
import com.chipsupply.entity.User;
import com.chipsupply.security.JwtAuthenticationFilter;
import com.chipsupply.security.JwtService;
import com.chipsupply.service.impl.PartServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = QuoteCandidateMysqlTest.Config.class, properties = "spring.sql.init.mode=never")
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "CHIP_TEST_DB_URL", matches = "jdbc:mysql://[^/]+/chip_reliability_test_[0-9a-f]{12}\\?.*")
class QuoteCandidateMysqlTest {
    private static final String PATH = "/api/procurement/quote-candidates";

    @Configuration
    @EnableAutoConfiguration(exclude = {DataSourceAutoConfiguration.class, UserDetailsServiceAutoConfiguration.class})
    @EnableTransactionManagement
    @MapperScan("com.chipsupply.mapper")
    @Import({MyBatisPlusConfig.class, SecurityConfig.class, JwtAuthenticationFilter.class,
            GlobalExceptionHandler.class, PartServiceImpl.class, QuoteCandidateController.class})
    static class Config {
        @Bean DataSource dataSource() {
            return new DriverManagerDataSource(System.getenv("CHIP_TEST_DB_URL"),
                    System.getenv("CHIP_TEST_DB_USER"), System.getenv("CHIP_TEST_DB_PASSWORD"));
        }

        @Bean JwtService jwtService() {
            return new JwtService(UUID.randomUUID().toString(), 5);
        }
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;

    private String authorization;

    @BeforeEach void createAgent() {
        jdbc.update("INSERT INTO `user`(username,password,role) VALUES('quote-fixture-agent','unused','agent')");
        User user = new User();
        user.setUsername("quote-fixture-agent");
        authorization = "Bearer " + jwt.createToken(user);
    }

    @AfterEach void cleanFixtures() {
        jdbc.update("DELETE FROM inventory WHERE part_id IN (SELECT id FROM part WHERE part_code LIKE 'QUOTE-FIXTURE-%')");
        jdbc.update("DELETE FROM part WHERE part_code LIKE 'QUOTE-FIXTURE-%'");
        jdbc.update("DELETE FROM supplier WHERE supplier_code LIKE 'QUOTE-FIXTURE-%'");
        jdbc.update("DELETE FROM `user` WHERE username='quote-fixture-agent'");
    }

    @Test void findsCandidateInventoryOutsideTheOldPageAndPreservesMissingFacts() throws Exception {
        mvc.perform(get(PATH).param("name", "Q-CHIP")).andExpect(status().isUnauthorized());
        jdbc.update("""
                INSERT INTO supplier(id,supplier_code,name,credit_rating,status,deleted) VALUES
                (31001,'QUOTE-FIXTURE-ON','Active supplier','A',1,0),
                (31002,'QUOTE-FIXTURE-OFF','Inactive supplier','B',2,0),
                (31003,'QUOTE-FIXTURE-DEL','Deleted supplier','A',1,1)
                """);
        jdbc.update("""
                INSERT INTO part(id,part_code,name,model,manufacturer_part_number,purchase_price,supplier_id) VALUES
                (32001,'QUOTE-FIXTURE-A','Candidate A',NULL,'Q-CHIP',1.50,31001),
                (32002,'QUOTE-FIXTURE-B','Candidate B','Q-CHIP',NULL,2.00,31002),
                (32003,'QUOTE-FIXTURE-C','Q-CHIP Candidate C',NULL,NULL,1.00,31003)
                """);
        jdbc.update("""
                INSERT INTO inventory(part_id,current_quantity,safety_stock,warehouse_location,deleted,create_time)
                VALUES (32001,120,15,'A-01',0,'2025-01-01'), (32003,90,10,'B-01',1,'2025-01-01')
                """);
        jdbc.update("UPDATE part SET manufacturer='Test',package_type='QFN' WHERE id=32001");
        insertParts(1000, "Unrelated parts");
        jdbc.update("""
                INSERT INTO inventory(part_id,current_quantity,create_time)
                SELECT id,10,'2025-02-01' FROM part WHERE part_code LIKE 'QUOTE-FIXTURE-BULK-%'
                """);

        mvc.perform(quote("Q-CHIP"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.parts.length()").value(3))
                .andExpect(jsonPath("$.data.parts[?(@.id == 32001)].manufacturerPartNumber").value("Q-CHIP"))
                .andExpect(jsonPath("$.data.parts[?(@.id == 32001)].packageType").value("QFN"))
                .andExpect(jsonPath("$.data.inventories.32001.currentQuantity").value(120))
                .andExpect(jsonPath("$.data.inventories.32001.safetyStock").value(15))
                .andExpect(jsonPath("$.data.inventories.32002").doesNotExist())
                .andExpect(jsonPath("$.data.inventories.32003").doesNotExist())
                .andExpect(jsonPath("$.data.suppliers.31001.creditRating").value("A"))
                .andExpect(jsonPath("$.data.suppliers.31002.status").value(2))
                .andExpect(jsonPath("$.data.suppliers.31003").doesNotExist());
    }

    @Test void resolvesExactModelAndPackageEvenWithManyPrefixMatches() throws Exception {
        insertParts(101, "AX1000");
        jdbc.update("INSERT INTO part(part_code,name,model,package_type,purchase_price) VALUES "
                + "('QUOTE-FIXTURE-A','Voltage regulator','AX100','QFN',10),"
                + "('QUOTE-FIXTURE-B','Voltage regulator','AX100','SOP',5)");
        mvc.perform(quote("AX100")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.parts.length()").value(2));
        mvc.perform(quote("AX100 QFN")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.parts.length()").value(1))
                .andExpect(jsonPath("$.data.parts[0].partCode").value("QUOTE-FIXTURE-A"));
    }

    @Test void returnsAllOneHundredMatchesAndRejectsAnAdditionalMatch() throws Exception {
        insertParts(100, "Broad quote");
        mvc.perform(quote("Broad quote"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.parts.length()").value(100));
        jdbc.update("""
                INSERT INTO part(part_code,name,purchase_price) VALUES('QUOTE-FIXTURE-EXTRA','Broad quote',1)
                """);
        mvc.perform(quote("Broad quote"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.data.reason").value("TOO_MANY_CANDIDATES"))
                .andExpect(jsonPath("$.data.parts").doesNotExist());
    }

    @Test void distinguishesAnUnmatchedQueryFromAnEmptyKeyword() throws Exception {
        mvc.perform(quote("No matching part"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.parts").isEmpty())
                .andExpect(jsonPath("$.data.suppliers").isEmpty())
                .andExpect(jsonPath("$.data.inventories").isEmpty());
        mvc.perform(quote(" "))
                .andExpect(jsonPath("$.code").value(400));
        mvc.perform(get(PATH).header("Authorization", authorization))
                .andExpect(jsonPath("$.code").value(400));
    }

    private MockHttpServletRequestBuilder quote(String name) {
        return get(PATH).header("Authorization", authorization).param("name", name);
    }

    private void insertParts(int count, String name) {
        jdbc.update("""
                INSERT INTO part(part_code,name,purchase_price)
                WITH RECURSIVE seq(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM seq WHERE n < ?)
                SELECT CONCAT('QUOTE-FIXTURE-BULK-',n),?,1 FROM seq
                """, count, name);
    }
}
