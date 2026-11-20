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

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Test double for the subtitle server: answers each window with one word ({@code "w<index>."} spoken 0.1–0.5 s into
 * the window's core), after an optional delay or a gate the test opens; can fail its first calls as "unavailable".
 * One window can be marked as cached: it is answered, flagged as cached, even while the others fail.
 * Records the order windows were requested in and the peak number of requests in progress at once.
 */
final class StubTranscriptionClient implements TranscriptionClient {

    // -= Variables =-
    final List<Integer> requested = new CopyOnWriteArrayList<>();
    private final AtomicInteger inProgress = new AtomicInteger();
    final AtomicInteger peakInProgress = new AtomicInteger();
    private final AtomicInteger unavailableLeft = new AtomicInteger();
    private volatile Duration delay = Duration.ZERO;
    private volatile CountDownLatch gate = new CountDownLatch(0);
    private volatile int cachedWindow = -1;

    // -= Functions =-
    @Override
    public WindowTranscript transcribe(AudioWindow window) {
        requested.add(window.index());
        peakInProgress.accumulateAndGet(inProgress.incrementAndGet(), Math::max);
        try {
            if (!gate.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("test gate never opened");
            }
            boolean cached = window.index() == cachedWindow;
            // A cache hit still works during an outage; it arrives last here, after the other windows failed
            Thread.sleep(cached ? delay.plusMillis(100) : delay);
            if (!cached && unavailableLeft.getAndDecrement() > 0) {
                throw new SubtitlesUnavailableException("server down", null);
            }
            long start = window.coreStartUs();
            return new WindowTranscript(window.index(),
                    List.of(new TimedWord("w" + window.index() + ".", start + 100_000, start + 500_000)), cached);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SubtitlesUnavailableException("interrupted", e);
        } finally {
            inProgress.decrementAndGet();
        }
    }

    void respondAfter(Duration responseDelay) {
        this.delay = responseDelay;
    }

    void failNext(int calls) {
        unavailableLeft.set(calls);
    }

    void serveFromCache(int windowIndex) {
        cachedWindow = windowIndex;
    }

    void holdUntilOpened() {
        gate = new CountDownLatch(1);
    }

    void open() {
        gate.countDown();
    }
}
