/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
// Written by Claude to speed up the testing process
package comp3011.subtitles;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Test double for the audio reader: {@code count} windows of exactly 12 s holding 1 s of
 * silence, optionally failing its
 * first reads like a removed drive. Records whether it was closed and from which thread it was used.
 */
final class StubWindowSource implements WindowSource {

    // -= Variables =-
    static final long WINDOW_US = 12_000_000L;

    private final int count;
    private final AtomicInteger failuresLeft;
    final AtomicBoolean closed = new AtomicBoolean();
    final AtomicInteger reads = new AtomicInteger();
    final AtomicInteger readAttempts = new AtomicInteger();
    volatile String lastThreadName;

    StubWindowSource(int count, int failingReads) {
        this.count = count;
        this.failuresLeft = new AtomicInteger(failingReads);
    }

    // -= Functions =-
    @Override
    public int windowCount() {
        return count;
    }

    @Override
    public int indexAt(long mediaUs) {
        lastThreadName = Thread.currentThread().getName();
        return (int) Math.max(0, Math.min(count - 1, mediaUs / WINDOW_US));
    }

    @Override
    public AudioWindow read(int index) throws IOException {
        lastThreadName = Thread.currentThread().getName();
        readAttempts.incrementAndGet();
        if (failuresLeft.getAndDecrement() > 0) {
            throw new IOException("drive removed");
        }
        reads.incrementAndGet();
        long start = index * WINDOW_US;
        return new AudioWindow(index, start, start + WINDOW_US, Math.max(0, start - 1_000_000),
                new byte[44 + 32_000]);
    }

    @Override
    public void close() {
        lastThreadName = Thread.currentThread().getName();
        closed.set(true);
    }
}
