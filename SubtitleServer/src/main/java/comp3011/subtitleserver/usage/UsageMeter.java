/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver.usage;

import java.util.concurrent.atomic.AtomicLong;

import org.springframework.stereotype.Component;

/**
 * Cumulative transcription usage in seconds, reported by {@code GET /api/v1/global/usage}.
 *
 * <p>Invariant: the total equals the sum of every recorded upstream call and never decreases. Guard: one
 * {@link AtomicLong} of whole microseconds updated with {@code addAndGet}, so concurrent requests can't lose updates,
 * and integer addition makes the total independent of arrival order (a shared {@code double} could drift). Only
 * real upstream calls are recorded — never cache hits or failed calls. Lives for the server process.
 */
@Component
public class UsageMeter {

    // -= Variables =-
    private static final double MICROSECONDS_PER_SECOND = 1_000_000.0;
    private final AtomicLong totalMicroseconds = new AtomicLong();

    // -= Functions =-
    /**
     * Adds one upstream call's usage.
     *
     * @param seconds usage reported by the provider for that call
     * @throws IllegalArgumentException for a negative or non-finite value, which would break the invariant
     */
    public void record(double seconds) {
        if (!Double.isFinite(seconds) || seconds < 0) {
            throw new IllegalArgumentException("Usage must be a finite, non-negative number of seconds: " + seconds);
        }
        totalMicroseconds.addAndGet(Math.round(seconds * MICROSECONDS_PER_SECOND));
    }

    /**
     * Returns the cumulative usage so far.
     *
     * @return total seconds since the server started
     */
    public double totalSeconds() {
        return totalMicroseconds.get() / MICROSECONDS_PER_SECOND;
    }
}
