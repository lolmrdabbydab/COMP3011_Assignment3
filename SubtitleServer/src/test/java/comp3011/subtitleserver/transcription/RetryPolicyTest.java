/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
// Written by Claude to speed up the testing process
package comp3011.subtitleserver.transcription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

/**
 * Retry rules on a fake clock: only retryable failures repeat, delays grow and are capped, the overall budget is
 * never exceeded, and an interrupt stops retrying with the interrupt flag preserved.
 */
class RetryPolicyTest {

    // -= Variables =-
    private final AtomicLong clockNs = new AtomicLong();
    private final List<Duration> sleeps = new ArrayList<>();

    // Fake sleeper advances the fake clock, so budgets are tested without real waiting
    private RetryPolicy policy(int attempts, Duration budget, double jitter) {
        return new RetryPolicy(attempts, Duration.ofMillis(500), Duration.ofSeconds(4), budget, delay -> {
            sleeps.add(delay);
            clockNs.addAndGet(delay.toNanos());
        }, () -> jitter, clockNs::get);
    }

    private static UpstreamUnavailableException unavailable() {
        return new UpstreamUnavailableException("down", null);
    }

    // -= Tests =-
    @Test
    void delaysDoubleUpToTheCapWithHalfOfEachDelayRandomised() {
        RetryPolicy noJitter = policy(10, Duration.ofMinutes(1), 0.0);
        RetryPolicy fullJitter = policy(10, Duration.ofMinutes(1), 1.0);

        assertThat(List.of(2, 3, 4, 5, 6).stream().map(noJitter::delayBefore).toList())
                .containsExactly(Duration.ofMillis(250), Duration.ofMillis(500), Duration.ofMillis(1000),
                        Duration.ofMillis(2000), Duration.ofMillis(2000));
        assertThat(fullJitter.delayBefore(6)).isEqualTo(Duration.ofSeconds(4));
    }

    @Test
    void retriesUnavailableUntilSuccess() {
        AtomicInteger attempts = new AtomicInteger();

        String result = policy(3, Duration.ofMinutes(1), 0.0).call(() -> {
            if (attempts.incrementAndGet() < 3) {
                throw unavailable();
            }
            return "ok";
        });

        assertThat(result).isEqualTo("ok");
        assertThat(attempts).hasValue(3);
        assertThat(sleeps).hasSize(2);
    }

    @Test
    void rejectedIsNeverRetried() {
        AtomicInteger attempts = new AtomicInteger();

        assertThatThrownBy(() -> policy(3, Duration.ofMinutes(1), 0.0).call(() -> {
            attempts.incrementAndGet();
            throw new UpstreamRejectedException("bad key", null);
        })).isInstanceOf(UpstreamRejectedException.class);
        assertThat(attempts).hasValue(1);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void stopsBeforeTheOverallBudgetWouldBeExceeded() {
        AtomicInteger attempts = new AtomicInteger();

        assertThatThrownBy(() -> policy(10, Duration.ofMillis(800), 0.0).call(() -> {
            attempts.incrementAndGet();
            throw unavailable();
        })).isInstanceOf(UpstreamUnavailableException.class);
        assertThat(attempts).hasValue(3);
        assertThat(clockNs.get()).isLessThan(Duration.ofMillis(800).toNanos());
    }

    @Test
    void interruptStopsRetryingAndKeepsTheFlag() {
        RetryPolicy interrupted = new RetryPolicy(5, Duration.ofMillis(500), Duration.ofSeconds(4),
                Duration.ofMinutes(1), delay -> {
                    throw new InterruptedException("shutdown");
                }, () -> 0.0, clockNs::get);
        AtomicInteger attempts = new AtomicInteger();
        try {
            assertThatThrownBy(() -> interrupted.call(() -> {
                attempts.incrementAndGet();
                throw unavailable();
            })).isInstanceOf(UpstreamUnavailableException.class);
            assertThat(attempts).hasValue(1);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }
}
