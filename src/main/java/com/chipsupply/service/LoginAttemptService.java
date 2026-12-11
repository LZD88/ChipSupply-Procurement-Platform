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
        if (accountAttempts > accountLimit) {
            throw new LoginRateLimitExceeded(window.toSeconds());
        }
        long ipAttempts = reserve(ipKey(remoteAddress), localKey("ip", remoteAddress));
        if (ipAttempts > ipLimit) {
            throw new LoginRateLimitExceeded(window.toSeconds());
        }
    }

    public void recordSuccess(String username, String remoteAddress) {
        deleteCounter(accountKey(username), localKey("account", username));
        deleteCounter(ipKey(remoteAddress), localKey("ip", remoteAddress));
    }

    private long reserve(String redisKey, String localKey) {
        long localAttempts = incrementLocal(localKey);
        long sharedAttempts = 0;
        try {
            Long count = redis.execute(
                    INCREMENT_WITH_TTL, List.of(redisKey), Long.toString(window.toSeconds())
            );
            sharedAttempts = count == null ? 0 : count;
        } catch (Exception ignored) {
            // Local counters keep the instance protected while Redis is unavailable.
        }
        return Math.max(localAttempts, sharedAttempts);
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
        String boundedKey = local.size() < 10000 || local.containsKey(key) ? key : "overflow";
        long now = Instant.now().getEpochSecond();
        return local.compute(boundedKey, (ignored, value) -> value == null || value.expiresAt <= now
                ? new LocalWindow(1, now + window.toSeconds())
                : new LocalWindow(value.count + 1, value.expiresAt)).count;
    }

    private void evictExpiredLocal() {
        if (local.size() < 10000) {
            return;
        }
        long now = Instant.now().getEpochSecond();
        local.entrySet().removeIf(entry -> entry.getValue().expiresAt <= now);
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
