package com.chipsupply;

import com.chipsupply.config.SecurityConfig;
import com.chipsupply.config.WebMvcConfig;
import com.chipsupply.mapper.UserMapper;
import com.chipsupply.security.JwtAuthenticationFilter;
import com.chipsupply.security.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = CorsSecurityTest.TestApplication.class, properties = {
        "chipsupply.cors.allowed-origins=https://console.example.test",
        "chipsupply.security.jwt-secret=test-secret-test-secret-test-secret-test-secret",
})
@AutoConfigureMockMvc
class CorsSecurityTest {

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(exclude = {DataSourceAutoConfiguration.class, UserDetailsServiceAutoConfiguration.class})
    @Import({SecurityConfig.class, WebMvcConfig.class, JwtAuthenticationFilter.class, TestController.class})
    static class TestApplication {
    }

    @RestController
    static class TestController {
        @PostMapping("/api/orders/create")
        String create() {
            return "created";
        }
    }

    @MockBean
    JwtService jwtService;

    @MockBean
    UserMapper userMapper;

    @Autowired
    MockMvc mvc;

    @Test
    void allowlistedPreflightSucceedsWithoutAuthentication() throws Exception {
        mvc.perform(options("/api/orders/create")
                        .header(HttpHeaders.ORIGIN, "https://console.example.test")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Authorization,X-Request-Id"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://console.example.test"));
    }

    @Test
    void unknownOriginIsRejected() throws Exception {
        mvc.perform(options("/api/orders/create")
                        .header(HttpHeaders.ORIGIN, "https://evil.example.test")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isForbidden());
    }
}
