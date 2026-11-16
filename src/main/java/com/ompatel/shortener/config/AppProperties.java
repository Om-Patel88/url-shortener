package com.ompatel.shortener.config;

import java.time.Duration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("app")
public record AppProperties(
        @DefaultValue("http://localhost:8080") @NotBlank String baseUrl,
        @DefaultValue("2176451889127") long codeMultiplier,
        @DefaultValue("dev-only-salt") @NotBlank String visitorSalt,
        @DefaultValue("false") boolean trustForwardedHeaders,
        @DefaultValue @Valid Cache cache,
        @DefaultValue @Valid Clicks clicks,
        @DefaultValue @Valid RateLimit rateLimit) {

    public AppProperties {
        // shortUrl is built as baseUrl + "/" + code
        while (baseUrl != null && baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
    }

    public record Cache(
            @DefaultValue("10000") @Positive long maxSize,
            @DefaultValue("10m") @NotNull Duration ttl,
            @DefaultValue("30s") @NotNull Duration missTtl) {
    }

    public record Clicks(
            @DefaultValue("10000") @Positive int queueCapacity,
            @DefaultValue("500") @Positive int batchSize,
            @DefaultValue("1s") @NotNull Duration flushInterval) {
    }

    public record RateLimit(
            @DefaultValue("10") @Min(1) int createCapacity,
            @DefaultValue("10") @Min(1) int createRefillPerMinute,
            @DefaultValue("120") @Min(1) int apiCapacity,
            @DefaultValue("120") @Min(1) int apiRefillPerMinute,
            @DefaultValue("10m") @NotNull Duration idleExpiry) {
    }
}
