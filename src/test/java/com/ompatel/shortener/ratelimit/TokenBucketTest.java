package com.ompatel.shortener.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

class TokenBucketTest {

    private final AtomicLong now = new AtomicLong(1_000_000L);

    private TokenBucket bucket(int capacity, int perMinute) {
        return new TokenBucket(capacity, perMinute, Duration.ofMinutes(1), now::get);
    }

    private void advance(Duration d) {
        now.addAndGet(d.toNanos());
    }

    @Test
    void allowsABurstUpToCapacityThenBlocks() {
        TokenBucket b = bucket(10, 10);
        for (int i = 0; i < 10; i++) {
            assertThat(b.tryConsume()).as("request %d", i).isTrue();
        }
        assertThat(b.tryConsume()).isFalse();
    }

    @Test
    void refillsAtTheConfiguredRate() {
        TokenBucket b = bucket(10, 10); // one token every 6 seconds
        for (int i = 0; i < 10; i++) {
            b.tryConsume();
        }
        assertThat(b.timeUntilNextToken()).isBetween(Duration.ofMillis(5999), Duration.ofMillis(6001));

        advance(Duration.ofSeconds(5));
        assertThat(b.tryConsume()).isFalse();
        assertThat(b.timeUntilNextToken()).isBetween(Duration.ofMillis(999), Duration.ofMillis(1001));

        advance(Duration.ofMillis(1001));
        assertThat(b.tryConsume()).isTrue();
        assertThat(b.tryConsume()).isFalse();
    }

    @Test
    void neverHoldsMoreThanCapacity() {
        TokenBucket b = bucket(3, 60);
        advance(Duration.ofHours(1));
        int allowed = 0;
        while (b.tryConsume()) {
            allowed++;
        }
        assertThat(allowed).isEqualTo(3);
    }

    @Test
    void timeGoingBackwardsDoesNotAddTokens() {
        TokenBucket b = bucket(1, 1);
        assertThat(b.tryConsume()).isTrue();
        now.addAndGet(-Duration.ofMinutes(5).toNanos());
        assertThat(b.tryConsume()).isFalse();
    }

    @Test
    void handsOutExactlyCapacityTokensUnderContention() throws InterruptedException {
        TokenBucket b = bucket(100, 1);
        AtomicInteger allowed = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        for (int i = 0; i < 1000; i++) {
            pool.submit(() -> {
                start.await();
                if (b.tryConsume()) {
                    allowed.incrementAndGet();
                }
                return null;
            });
        }
        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        assertThat(allowed).hasValue(100);
    }

    @Test
    void rejectsNonsenseSettings() {
        assertThatThrownBy(() -> bucket(0, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bucket(10, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
