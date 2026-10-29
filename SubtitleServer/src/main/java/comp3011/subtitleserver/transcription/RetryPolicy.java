/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver.transcription;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Bounded retry with exponential backoff and jitter for calls that fail with {@link UpstreamUnavailableException}.
 *
 * <p>Rules: only "unavailable" failures are retried (a {@link UpstreamRejectedException} passes straight through);
 * at most {@code maxAttempts} attempts; no new attempt starts once the overall time budget would be exceeded, so
 * separate waits never multiply past it; delays double from {@code baseDelay} up to {@code maxDelay}, then half of
 * each delay is randomised so many clients retrying together don't hit the provider in lock-step. An interrupt during
 * a backoff wait stops retrying and keeps the thread's interrupt flag set. Stateless between calls, so one instance is
 * shared by all request threads.
 */
public final class RetryPolicy {

    /**
     * Waits between attempts; replaced in tests so no real time passes.
     */
    @FunctionalInterface
    public interface Sleeper {

        /**
         * Blocks the calling thread for the given delay.
         *
         * @param delay how long to wait
         * @throws InterruptedException if the thread is interrupted while waiting
         */
        void sleep(Duration delay) throws InterruptedException;
    }

    // -= Variables =-
    private final int maxAttempts;
    private final Duration baseDelay;
    private final Duration maxDelay;
    private final Duration totalBudget;
    private final Sleeper sleeper;
    private final DoubleSupplier jitter;
    private final LongSupplier nanoClock;

    // -= Constructors =-
    /**
     * Creates a policy that really sleeps, with random jitter and the system clock.
     *
     * @param maxAttempts attempts including the first, at least 1
     * @param baseDelay   delay before the second attempt (before jitter)
     * @param maxDelay    cap on any single delay
     * @param totalBudget overall time allowed for all attempts and waits
     */
    public RetryPolicy(int maxAttempts, Duration baseDelay, Duration maxDelay, Duration totalBudget) {
        this(maxAttempts, baseDelay, maxDelay, totalBudget, Thread::sleep,
                () -> ThreadLocalRandom.current().nextDouble(), System::nanoTime);
    }

    // Seam for tests: fake sleeper, fixed jitter & a controllable clock make retries deterministic
    RetryPolicy(int maxAttempts, Duration baseDelay, Duration maxDelay, Duration totalBudget, Sleeper sleeper,
            DoubleSupplier jitter, LongSupplier nanoClock) {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1, was " + maxAttempts);
        }
        this.maxAttempts = maxAttempts;
        this.baseDelay = baseDelay;
        this.maxDelay = maxDelay;
        this.totalBudget = totalBudget;
        this.sleeper = sleeper;
        this.jitter = jitter;
        this.nanoClock = nanoClock;
    }

    // -= Functions =-
    /**
     * Runs {@code attempt} until it succeeds, is rejected, or the attempt or time budget runs out.
     *
     * @param attempt one try at the remote call
     * @param <T>     result type
     * @return the first successful result
     * @throws UpstreamUnavailableException the last failure, once no further attempt is allowed
     * @throws UpstreamRejectedException    immediately, without retrying
     */
    public <T> T call(Supplier<T> attempt) {
        long deadlineNs = nanoClock.getAsLong() + totalBudget.toNanos();
        for (int attemptNumber = 1;; attemptNumber++) {
            try {
                return attempt.get();
            } catch (UpstreamUnavailableException failure) {
                Duration delay = delayBefore(attemptNumber + 1);
                boolean outOfAttempts = attemptNumber >= maxAttempts;
                boolean outOfTime = nanoClock.getAsLong() + delay.toNanos() >= deadlineNs;
                if (outOfAttempts || outOfTime) {
                    throw failure;
                }
                waitBeforeRetry(delay, failure);
            }
        }
    }

    // Exponential growth capped at maxDelay, then "equal jitter": half fixed, half random
    Duration delayBefore(int attemptNumber) {
        long exponentialMs = baseDelay.toMillis() << Math.min(attemptNumber - 2, 20);
        long cappedMs = Math.min(exponentialMs, maxDelay.toMillis());
        return Duration.ofMillis(cappedMs / 2 + Math.round(cappedMs / 2.0 * jitter.getAsDouble()));
    }

    // Interrupt = shutdown or cancelled request: stop retrying but keep the flag for the caller
    private void waitBeforeRetry(Duration delay, UpstreamUnavailableException failure) {
        try {
            sleeper.sleep(delay);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            failure.addSuppressed(interrupted);
            throw failure;
        }
    }
}
