package com.chipsupply.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/** Atomically reserves login attempts by account and source IP before password verification. */
@Service
public class LoginAttemptService {
    private static final int LOCAL_WINDOW_LIMIT = 10_000;
    private static final DefaultRedisScript<Long> INCREMENT_WITH_TTL = new DefaultRedisScript<>(
            "local count = redis.call('INCR', KEYS[1]) "
                    + "if count == 1 or redis.call('TTL', KEYS[1]) < 0 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end "
                    + "return count",
            Long.class
    );

    private final StringRedisTemplate redis;
    private final int accountLimit;
    private final int ipLimit;
    private final Duration window;
    private final ConcurrentHashMap<String, LocalWindow> local = new ConcurrentHashMap<>();

    public LoginAttemptService(
            StringRedisTemplate redis,
            @Value("${chipsupply.login.account-attempt-limit:5}") int accountLimit,
            @Value("${chipsupply.login.ip-attempt-limit:20}") int ipLimit,
            @Value("${chipsupply.login.window-seconds:900}") long windowSeconds) {
        if (accountLimit < 1 || ipLimit < 1 || windowSeconds < 1) {
            throw new IllegalArgumentException("Login attempt limits must be positive");
        }
        this.redis = redis;
        this.accountLimit = accountLimit;
        this.ipLimit = ipLimit;
        this.window = Duration.ofSeconds(windowSeconds);
    }

    public void reserveAttempt(String username, String remoteAddress) {
        long accountAttempts = reserve(accountKey(username), localKey("account", username));
        long ipAttempts = reserve(ipKey(remoteAddress), localKey("ip", remoteAddress));
        if (accountAttempts > accountLimit || ipAttempts > ipLimit) {
            throw new LoginRateLimitExceeded(window.toSeconds());
        }
    }

    public void recordSuccess(String username) {
        // Only clear the account window; the shared source-IP window must not be resettable by one valid login.
        deleteCounter(accountKey(username), localKey("account", username));
    }

    private long reserve(String redisKey, String localKey) {
        try {
            Long count = redis.execute(
                    INCREMENT_WITH_TTL, List.of(redisKey), Long.toString(window.toSeconds())
            );
            if (count != null) {
                local.remove(localKey);
                return count;
            }
        } catch (Exception ignored) {
            // Local counters keep the instance protected only while Redis is unavailable.
        }
        return incrementLocal(localKey);
    }

    private void deleteCounter(String redisKey, String localKey) {
        try {
            redis.delete(redisKey);
        } catch (Exception ignored) {
            // The local counter is cleared below even when Redis is unavailable.
        }
        local.remove(localKey);
    }

    private long incrementLocal(String key) {
        evictExpiredLocal();
        if (local.size() >= LOCAL_WINDOW_LIMIT && !local.containsKey(key)) {
            evictOldestLocalWindow();
        }
        long now = Instant.now().getEpochSecond();
        return local.compute(key, (ignored, value) -> value == null || value.expiresAt <= now
                ? new LocalWindow(1, now + window.toSeconds())
                : new LocalWindow(value.count + 1, value.expiresAt)).count;
    }

    private void evictExpiredLocal() {
        if (local.size() < LOCAL_WINDOW_LIMIT) {
            return;
        }
        long now = Instant.now().getEpochSecond();
        local.entrySet().removeIf(entry -> entry.getValue().expiresAt <= now);
    }

    private void evictOldestLocalWindow() {
        String oldestKey = null;
        long oldestExpiry = Long.MAX_VALUE;
        for (var entry : local.entrySet()) {
            if (entry.getValue().expiresAt < oldestExpiry) {
                oldestExpiry = entry.getValue().expiresAt;
                oldestKey = entry.getKey();
            }
        }
        if (oldestKey != null) {
            local.remove(oldestKey);
        }
    }

    private static String accountKey(String username) {
        return "chipsupply:auth:attempt:account:" + digest(username);
    }

    private static String ipKey(String remoteAddress) {
        return "chipsupply:auth:attempt:ip:" + digest(remoteAddress);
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
