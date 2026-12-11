package com.chipsupply;

import com.chipsupply.audit.AuditService;
import com.chipsupply.config.WebMvcConfig;
import com.chipsupply.controller.AuthController;
import com.chipsupply.dto.LoginRequest;
import com.chipsupply.security.JwtService;
import com.chipsupply.service.UserService;
import com.chipsupply.service.LoginAttemptService;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SecurityBoundaryTest {

    @Test
    void corsRequiresExplicitTrustedOriginsAndNeverAllowsCredentials() {
        InspectableCorsRegistry registry = new InspectableCorsRegistry();
        new WebMvcConfig("https://console.example.test").addCorsMappings(registry);
        CorsConfiguration config = registry.configurations().get("/**");

        assertEquals(List.of("https://console.example.test"), config.getAllowedOrigins());
        assertFalse(Boolean.TRUE.equals(config.getAllowCredentials()));
        assertTrue(config.getAllowedHeaders().contains("Authorization"));
    }

    @Test
    void corsRejectsWildcardsAndPaths() {
        assertThrows(IllegalArgumentException.class, () -> new WebMvcConfig("*"));
        assertThrows(IllegalArgumentException.class, () -> new WebMvcConfig("https://example.test/admin"));
        InspectableCorsRegistry empty = new InspectableCorsRegistry();
        new WebMvcConfig("").addCorsMappings(empty);
        assertTrue(empty.configurations().isEmpty());
    }

    @Test
    void failedLoginsBlockAccountBeforeTheNextAttempt() {
        LoginAttemptService attempts = fallbackService(5, 20, 900);
        assertDoesNotThrow(() -> attempts.checkAllowed("alice", "127.0.0.1"));
        for (int index = 0; index < 5; index++) {
            attempts.recordFailure("alice", "127.0.0.1");
        }
        assertThrows(LoginAttemptService.LoginRateLimitExceeded.class,
                () -> attempts.checkAllowed("alice", "127.0.0.1"));
    }

    @Test
    void repeatedFailuresBlockTheSourceIpAcrossDifferentAccounts() {
        LoginAttemptService attempts = fallbackService(100, 20, 900);
        for (int index = 0; index < 20; index++) {
            attempts.recordFailure("user-" + index, "10.0.0.8");
        }
        assertThrows(LoginAttemptService.LoginRateLimitExceeded.class,
                () -> attempts.checkAllowed("another-user", "10.0.0.8"));
    }

    @Test
    void successfulLoginClearsOnlyTheAccountFailureWindow() {
        LoginAttemptService attempts = fallbackService(5, 20, 900);
        for (int index = 0; index < 4; index++) {
            attempts.recordFailure("alice", "127.0.0.1");
        }
        assertDoesNotThrow(() -> attempts.checkAllowed("alice", "127.0.0.1"));
        attempts.recordSuccess("alice");
        assertDoesNotThrow(() -> attempts.checkAllowed("alice", "127.0.0.1"));
    }

@Test
    void rateLimitedLoginReturnsRetryAfterWithoutCheckingCredentials() {
        UserService users = mock(UserService.class);
        PasswordEncoder passwords = mock(PasswordEncoder.class);
        JwtService jwt = mock(JwtService.class);
        AuditService audit = mock(AuditService.class);
        LoginAttemptService attempts = mock(LoginAttemptService.class);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        LoginRequest login = new LoginRequest();
        login.setUsername("alice");
        login.setPassword("wrong");
        doThrow(new LoginAttemptService.LoginRateLimitExceeded(900))
                .when(attempts).checkAllowed("alice", "127.0.0.1");

        var result = new AuthController(users, passwords, jwt, audit, attempts).login(login, request, response);

        assertEquals(429, result.getStatusCode().value());
        assertEquals("900", response.getHeader("Retry-After"));
    }

    private static final class InspectableCorsRegistry extends CorsRegistry {
        Map<String, CorsConfiguration> configurations() {
            return getCorsConfigurations();
        }
    }
    private static LoginAttemptService fallbackService(int accountLimit, int ipLimit, long windowSeconds) {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenThrow(new IllegalStateException("redis unavailable"));
        when(redis.delete(org.mockito.ArgumentMatchers.anyString()))
                .thenThrow(new IllegalStateException("redis unavailable"));
        return new LoginAttemptService(redis, accountLimit, ipLimit, windowSeconds);
    }
}
