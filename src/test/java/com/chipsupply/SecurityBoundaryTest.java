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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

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
        new WebMvcConfig("https://console.example.test:443/").addCorsMappings(registry);
        CorsConfiguration config = registry.configurations().get("/**");

        assertEquals(List.of("https://console.example.test"), config.getAllowedOrigins());
        assertFalse(Boolean.TRUE.equals(config.getAllowCredentials()));
        assertTrue(config.getAllowedHeaders().contains("Authorization"));
        assertTrue(config.getAllowedHeaders().contains("X-Request-Id"));
        assertTrue(config.getExposedHeaders().contains("X-Trace-Id"));
        assertTrue(config.getExposedHeaders().contains("Idempotency-Replayed"));
        assertTrue(config.getExposedHeaders().contains("X-ERP-Audit-Ref"));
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
    void attemptsBlockAccountAfterTheConfiguredLimit() {
        LoginAttemptService attempts = fallbackService(5, 20, 900);
        for (int index = 0; index < 5; index++) {
            assertDoesNotThrow(() -> attempts.reserveAttempt("alice", "127.0.0.1"));
        }
        assertThrows(LoginAttemptService.LoginRateLimitExceeded.class,
                () -> attempts.reserveAttempt("alice", "127.0.0.1"));
    }

    @Test
    void attemptsBlockTheSourceIpAcrossDifferentAccounts() {
        LoginAttemptService attempts = fallbackService(100, 20, 900);
        for (int index = 0; index < 20; index++) {
            int current = index;
            assertDoesNotThrow(() -> attempts.reserveAttempt("user-" + current, "10.0.0.8"));
        }
        assertThrows(LoginAttemptService.LoginRateLimitExceeded.class,
                () -> attempts.reserveAttempt("another-user", "10.0.0.8"));
    }

    @Test
    void successfulLoginClearsOnlyTheAccountAttemptWindow() {
        LoginAttemptService attempts = fallbackService(5, 20, 900);
        for (int index = 0; index < 4; index++) {
            assertDoesNotThrow(() -> attempts.reserveAttempt("alice", "127.0.0.1"));
        }
        attempts.recordSuccess("alice");
        for (int index = 0; index < 5; index++) {
            assertDoesNotThrow(() -> attempts.reserveAttempt("alice", "127.0.0.1"));
        }
    }

    @Test
    void successfulLoginDoesNotResetTheSharedSourceIpWindow() {
        LoginAttemptService attempts = fallbackService(100, 20, 900);
        for (int index = 0; index < 20; index++) {
            int current = index;
            assertDoesNotThrow(() -> attempts.reserveAttempt("user-" + current, "10.0.0.8"));
        }
        assertThrows(LoginAttemptService.LoginRateLimitExceeded.class,
                () -> attempts.reserveAttempt("blocked-user", "10.0.0.8"));

        attempts.recordSuccess("user-0");

        assertThrows(LoginAttemptService.LoginRateLimitExceeded.class,
                () -> attempts.reserveAttempt("next-user", "10.0.0.8"));
    }

    @Test
    void sharedCountersBecomeAuthoritativeWhenRedisRecovers() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList(),
                org.mockito.ArgumentMatchers.anyString()))
                .thenThrow(new IllegalStateException("redis unavailable"))
                .thenReturn(1L);
        LoginAttemptService attempts = new LoginAttemptService(redis, 1, 100, 900);

        assertDoesNotThrow(() -> attempts.reserveAttempt("alice", "127.0.0.1"));
        assertDoesNotThrow(() -> attempts.reserveAttempt("alice", "127.0.0.1"));
    }

    @Test
    void localFallbackKeepsNewIdentitiesIsolatedAtCapacity() {
        LoginAttemptService attempts = fallbackService(5, 100_000, 900);
        for (int index = 0; index < 5_000; index++) {
            int current = index;
            attempts.reserveAttempt("seed-user-" + current, "seed-ip-" + current);
        }
        for (int index = 0; index < 25; index++) {
            int current = index;
            attempts.reserveAttempt("fresh-user-" + current, "fresh-ip-" + current);
        }
    }

    @Test
    void concurrentAttemptsCannotBypassTheAccountLimit() throws Exception {
        LoginAttemptService attempts = fallbackService(5, 100, 900);
        ExecutorService pool = Executors.newFixedThreadPool(12);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger allowed = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        try {
            for (int index = 0; index < 20; index++) {
                pool.submit(() -> {
                    start.await();
                    try {
                        attempts.reserveAttempt("alice", "127.0.0.1");
                        allowed.incrementAndGet();
                    } catch (LoginAttemptService.LoginRateLimitExceeded exception) {
                        rejected.incrementAndGet();
                    }
                    return null;
                });
            }
            start.countDown();
        } finally {
            pool.shutdown();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        }
        assertEquals(5, allowed.get());
        assertEquals(15, rejected.get());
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
                .when(attempts).reserveAttempt("alice", "127.0.0.1");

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
        when(redis.execute(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList(),
                org.mockito.ArgumentMatchers.anyString())).thenThrow(new IllegalStateException("redis unavailable"));
        when(redis.delete(org.mockito.ArgumentMatchers.anyString()))
                .thenThrow(new IllegalStateException("redis unavailable"));
        return new LoginAttemptService(redis, accountLimit, ipLimit, windowSeconds);
    }
}
