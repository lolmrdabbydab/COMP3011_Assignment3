/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
// Written by Claude to speed up the testing process
package comp3011.subtitleserver;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import comp3011.subtitleserver.transcription.Transcript;
import comp3011.subtitleserver.transcription.TranscriptionService;

/**
 * Test double for OpenAI: returns a canned transcript, optionally after a real blocking delay, or throws a chosen
 * failure. Counts calls and the peak number of calls in progress at once, so tests can prove requests really ran
 * concurrently. Injected explicitly by each test that uses it; never on the production classpath.
 */
public final class StubTranscriptionService implements TranscriptionService {

    // -= Variables =-
    /** Billed seconds of {@link #SPEECH}, used by tests to compute expected usage. */
    public static final double BILLED_SECONDS = 12.0;

    /** A 12 s transcript: one speech segment with two words, one non-speech segment with one word. */
    public static final Transcript SPEECH = new Transcript(11.99, BILLED_SECONDS,
            List.of(new Transcript.Segment(0.5, 2.0, "Run! Run!", 0.1, -0.3),
                    new Transcript.Segment(3.0, 5.0, "Thank you.", 0.9, -1.5)),
            List.of(new Transcript.Word("Run", 0.5, 1.0), new Transcript.Word("Run", 1.2, 1.8),
                    new Transcript.Word("Thank", 3.2, 3.6)));

    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicInteger inProgress = new AtomicInteger();
    private final AtomicInteger peakInProgress = new AtomicInteger();
    private volatile Duration delay = Duration.ZERO;
    private volatile RuntimeException failure;

    // -= Functions =-
    @Override
    public Transcript transcribe(byte[] wavAudio) {
        calls.incrementAndGet();
        peakInProgress.accumulateAndGet(inProgress.incrementAndGet(), Math::max);
        try {
            if (!delay.isZero()) {
                Thread.sleep(delay);
            }
            if (failure != null) {
                throw failure;
            }
            return SPEECH;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Stub interrupted", e);
        } finally {
            inProgress.decrementAndGet();
        }
    }

    /**
     * Makes every call block for {@code delay}, like a real remote call.
     *
     * @param delay how long each call takes
     */
    public void respondAfter(Duration delay) {
        this.delay = delay;
    }

    /**
     * Makes every call throw {@code failure}.
     *
     * @param failure the exception to throw
     */
    public void failWith(RuntimeException failure) {
        this.failure = failure;
    }

    /**
     * Number of transcribe calls so far.
     *
     * @return call count
     */
    public int calls() {
        return calls.get();
    }

    /**
     * Highest number of calls that were in progress at the same time.
     *
     * @return peak concurrency
     */
    public int peakConcurrentCalls() {
        return peakInProgress.get();
    }
}
