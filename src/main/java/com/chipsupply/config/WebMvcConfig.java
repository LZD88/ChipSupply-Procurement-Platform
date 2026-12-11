package com.chipsupply.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.net.URI;
import java.util.Arrays;
import java.util.List;

/**
 * 浏览器跨域只允许显式配置的可信来源；同源页面和 Agent 服务调用不依赖 CORS。
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    private final List<String> allowedOrigins;

    public WebMvcConfig(@Value("${chipsupply.cors.allowed-origins:}") String configuredOrigins) {
        List<String> configured = Arrays.stream(configuredOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .toList();
        if (configured.stream().anyMatch(origin -> origin.contains("*"))) {
            throw new IllegalArgumentException("chipsupply.cors.allowed-origins must not contain wildcards");
        }
        this.allowedOrigins = configured.stream()
                .map(WebMvcConfig::normalizeOrigin)
                .distinct()
                .toList();
        allowedOrigins.forEach(WebMvcConfig::validateOrigin);
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        if (allowedOrigins.isEmpty()) {
            return;
        }
        registry.addMapping("/**")
                .allowedOrigins(allowedOrigins.toArray(String[]::new))
                .allowedMethods("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS")
                .allowedHeaders("Authorization", "Content-Type", "X-Requested-With", "Idempotency-Key", "X-Request-Id", "X-Trace-Id", "traceparent")
                .exposedHeaders("X-Request-Id", "X-Trace-Id", "X-RateLimit-Limit", "X-RateLimit-Remaining", "Retry-After", "Idempotency-Replayed", "X-ERP-Audit-Ref")
                .allowCredentials(false)
                .maxAge(3600);
    }

    private static String normalizeOrigin(String origin) {
        String normalized = origin;
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        String defaultPort = normalized.regionMatches(true, 0, "https://", 0, 8) ? ":443" : ":80";
        if (normalized.endsWith(defaultPort)) {
            normalized = normalized.substring(0, normalized.length() - defaultPort.length());
        }
        return normalized;
    }

    private static void validateOrigin(String origin) {
        URI uri;
        try {
            uri = URI.create(origin);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Invalid CORS origin: " + origin, exception);
        }
        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null
                || uri.getFragment() != null || !(uri.getPath() == null || uri.getPath().isEmpty())) {
            throw new IllegalArgumentException("CORS origin must be an HTTP(S) origin without path or credentials: " + origin);
        }
    }
}
