package com.ompatel.shortener.ratelimit;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.ompatel.shortener.config.AppProperties;
import com.ompatel.shortener.web.ClientIp;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Per IP rate limit for the JSON API. Creating links has its own, much
 * smaller bucket. Redirects are not limited at all.
 */
@Component
public class RateLimitInterceptor implements HandlerInterceptor {

    private static final Duration MINUTE = Duration.ofMinutes(1);

    private final AppProperties.RateLimit config;
    private final boolean trustForwardedHeaders;
    // buckets for IPs we have not seen in a while are dropped, which is the same
    // as giving them a full bucket again
    private final Cache<String, TokenBucket> createBuckets;
    private final Cache<String, TokenBucket> apiBuckets;

    public RateLimitInterceptor(AppProperties props) {
        this.config = props.rateLimit();
        this.trustForwardedHeaders = props.trustForwardedHeaders();
        this.createBuckets = newCache(config.idleExpiry());
        this.apiBuckets = newCache(config.idleExpiry());
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        String ip = ClientIp.of(request, trustForwardedHeaders);
        TokenBucket bucket = isCreate(request)
                ? createBuckets.get(ip, k -> new TokenBucket(config.createCapacity(), config.createRefillPerMinute(), MINUTE, System::nanoTime))
                : apiBuckets.get(ip, k -> new TokenBucket(config.apiCapacity(), config.apiRefillPerMinute(), MINUTE, System::nanoTime));

        if (bucket.tryConsume()) {
            return true;
        }
        long retryAfter = Math.max(1, (long) Math.ceil(bucket.timeUntilNextToken().toMillis() / 1000.0));
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfter));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"error\":\"rate_limited\",\"message\":\"Too many requests, try again in "
                + retryAfter + " seconds\"}");
        return false;
    }

    private static boolean isCreate(HttpServletRequest request) {
        return "POST".equals(request.getMethod()) && "/api/links".equals(request.getRequestURI());
    }

    private static Cache<String, TokenBucket> newCache(Duration idleExpiry) {
        return Caffeine.newBuilder()
                .expireAfterAccess(idleExpiry)
                .maximumSize(100_000)
                .build();
    }
}
