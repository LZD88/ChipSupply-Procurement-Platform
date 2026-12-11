package com.chipsupply.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/** Counts failed logins by account and source IP; Redis shares state, local counters cover outages. */
@Service
public class LoginAttemptService {
    private final StringRedisTemplate redis;
    private final int accountLimit;
    private final int ipLimit;
    private final Duration window;
    private final ConcurrentHashMap<String, LocalWindow> local = new ConcurrentHashMap<>();

    public LoginAttemptService(
            StringRedisTemplate redis,
            @Value("${chipsupply.login.account-failure-limit:5}") int accountLimit,
            @Value("${chipsupply.login.ip-failure-limit:20}") int ipLimit,
            @Value("${chipsupply.login.window-seconds:900}") long windowSeconds) {
        if (accountLimit < 1 || ipLimit < 1 || windowSeconds < 1) {
            throw new IllegalArgumentException("Login failure limits must be positive");
        }
        this.redis = redis;
        this.accountLimit = accountLimit;
        this.ipLimit = ipLimit;
        this.window = Duration.ofSeconds(windowSeconds);
    }

    public void checkAllowed(String username, String remoteAddress) {
        long accountFailures = count(accountKey(username), localKey("account", username));
        long ipFailures = count(ipKey(remoteAddress), localKey("ip", remoteAddress));
        if (accountFailures >= accountLimit || ipFailures >= ipLimit) {
            throw new LoginRateLimitExceeded(window.toSeconds());
        }
    }

    public void recordFailure(String username, String remoteAddress) {
        incrementOrFallback(accountKey(username), localKey("account", username));
        incrementOrFallback(ipKey(remoteAddress), localKey("ip", remoteAddress));
    }

    public void recordSuccess(String username) {
        String key = accountKey(username);
        try {
            redis.delete(key);
        } catch (Exception ignored) {
            // Local counters still need to be cleared even when Redis is unavailable.
        }
        local.remove(localKey("account", username));
    }

    private long count(String redisKey, String localKey) {
        try {
            String value = redis.opsForValue().get(redisKey);
            return value == null ? 0 : Long.parseLong(value);
        } catch (Exception exception) {
            return currentLocal(localKey);
        }
    }

    private void incrementOrFallback(String redisKey, String localKey) {
        try {
            increment(redisKey);
        } catch (Exception exception) {
            incrementLocal(localKey);
        }
    }
    private void increment(String key) {
        Long current = redis.opsForValue().increment(key);
        if (current != null && current == 1) {
            redis.expire(key, window);
        }
    }

    private long currentLocal(String key) {
        LocalWindow value = local.get(key);
        if (value == null || value.expiresAt <= Instant.now().getEpochSecond()) {
            local.remove(key, value);
            return 0;
        }
        return value.count;
    }

    private void incrementLocal(String key) {
        if (local.size() > 10000) {
            local.clear();
        }
        long now = Instant.now().getEpochSecond();
        local.compute(key, (ignored, value) -> value == null || value.expiresAt <= now
                ? new LocalWindow(1, now + window.toSeconds())
                : new LocalWindow(value.count + 1, value.expiresAt));
    }

    private static String accountKey(String username) {
        return "chipsupply:auth:fail:account:" + digest(username);
    }

    private static String ipKey(String remoteAddress) {
        return "chipsupply:auth:fail:ip:" + digest(remoteAddress);
    }

    private static String localKey(String kind, String value) {
        return kind + ':' + digest(value);
    }

    private static String digest(String value) {
        String normalized = value == null ? "unknown" : value.trim().toLowerCase(Locale.ROOT);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(normalized.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private record LocalWindow(long count, long expiresAt) {
    }

    public static final class LoginRateLimitExceeded extends RuntimeException {
        private final long retryAfterSeconds;

        public LoginRateLimitExceeded(long retryAfterSeconds) {
            super("登录尝试过于频繁，请稍后重试");
            this.retryAfterSeconds = retryAfterSeconds;
        }

        public long retryAfterSeconds() {
            return retryAfterSeconds;
        }
    }
}
