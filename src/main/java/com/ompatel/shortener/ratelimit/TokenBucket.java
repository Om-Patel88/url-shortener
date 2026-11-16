package com.ompatel.shortener.ratelimit;

import java.time.Duration;
import java.util.function.LongSupplier;

/**
 * Classic token bucket. Starts full, every request takes one token, and
 * tokens drip back in at a steady rate up to the capacity. The time source
 * is passed in (nanoseconds) so tests can move time without sleeping.
 */
public class TokenBucket {

    private final int capacity;
    private final double tokensPerNano;
    private final LongSupplier nanoTime;

    private double tokens;
    private long lastRefill;

    public TokenBucket(int capacity, int refillTokens, Duration refillPeriod, LongSupplier nanoTime) {
        if (capacity < 1 || refillTokens < 1 || refillPeriod.isZero() || refillPeriod.isNegative()) {
            throw new IllegalArgumentException("capacity, refill and period must be positive");
        }
        this.capacity = capacity;
        this.tokensPerNano = (double) refillTokens / refillPeriod.toNanos();
        this.nanoTime = nanoTime;
        this.tokens = capacity;
        this.lastRefill = nanoTime.getAsLong();
    }

    public synchronized boolean tryConsume() {
        refill();
        if (tokens >= 1) {
            tokens -= 1;
            return true;
        }
        return false;
    }

    /** How long until at least one token is available again. */
    public synchronized Duration timeUntilNextToken() {
        refill();
        if (tokens >= 1) {
            return Duration.ZERO;
        }
        return Duration.ofNanos((long) Math.ceil((1 - tokens) / tokensPerNano));
    }

    private void refill() {
        long now = nanoTime.getAsLong();
        long elapsed = now - lastRefill;
        if (elapsed > 0) {
            tokens = Math.min(capacity, tokens + elapsed * tokensPerNano);
            lastRefill = now;
        }
    }
}
