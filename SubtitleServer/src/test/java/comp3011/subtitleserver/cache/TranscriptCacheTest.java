/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
// Written by Claude to speed up the testing process
package comp3011.subtitleserver.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import comp3011.subtitleserver.StubTranscriptionService;
import comp3011.subtitleserver.TestWav;
import comp3011.subtitleserver.transcription.Transcript;
import comp3011.subtitleserver.transcription.UpstreamUnavailableException;

/**
 * The cache's invariants with real threads and a real folder: one upstream call per key, failures shared but never
 * stored, entries that survive a restart and are served with upstream down, and corrupt files treated as misses.
 */
class TranscriptCacheTest {

    // -= Variables =-
    private static final int CALLERS = 50;
    private static final byte[] AUDIO = TestWav.silence(1_600);
    private static final Supplier<Transcript> UPSTREAM_DOWN = () -> {
        throw new UpstreamUnavailableException("down", null);
    };

    @TempDir
    Path folder;
    private final AtomicInteger upstreamCalls = new AtomicInteger();

    // -= Helpers =-
    private TranscriptCache cache(String model) {
        return new TranscriptCache(new TranscriptFiles(folder.toString()), model, "prompt");
    }

    private Transcript transcribe() {
        upstreamCalls.incrementAndGet();
        return StubTranscriptionService.SPEECH;
    }

    // Holds the upstream call open long enough for every caller to arrive
    private List<Future<TranscriptCache.Lookup>> askTogether(TranscriptCache cache, Supplier<Transcript> result)
            throws InterruptedException {
        CountDownLatch go = new CountDownLatch(1);
        List<Future<TranscriptCache.Lookup>> answers = new ArrayList<>();
        try (ExecutorService callers = Executors.newFixedThreadPool(CALLERS)) {
            for (int i = 0; i < CALLERS; i++) {
                answers.add(callers.submit(() -> {
                    go.await();
                    return cache.getOrTranscribe(AUDIO, () -> {
                        pause();
                        return result.get();
                    });
                }));
            }
            go.countDown();
        }
        return answers;
    }

    private static void pause() {
        try {
            TimeUnit.MILLISECONDS.sleep(300);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // -= Tests =-
    @Test
    void manyIdenticalRequestsMakeExactlyOneUpstreamCall() throws Exception {
        int notCached = 0;
        for (Future<TranscriptCache.Lookup> answer : askTogether(cache("whisper-1"), this::transcribe)) {
            assertThat(answer.get().transcript()).isEqualTo(StubTranscriptionService.SPEECH);
            notCached += answer.get().cached() ? 0 : 1;
        }

        assertThat(upstreamCalls).hasValue(1);
        assertThat(notCached).isEqualTo(1);
    }

    @Test
    void callersArrivingAtTheSameInstantNeverBothGoUpstream() throws Exception {
        TranscriptCache cache = cache("whisper-1");
        int racers = 8;
        int rounds = 500;
        CyclicBarrier sameInstant = new CyclicBarrier(racers);
        List<Future<?>> done = new ArrayList<>();
        try (ExecutorService callers = Executors.newFixedThreadPool(racers)) {
            for (int racer = 0; racer < racers; racer++) {
                done.add(callers.submit(() -> {
                    for (int round = 0; round < rounds; round++) {
                        sameInstant.await(10, TimeUnit.SECONDS);
                        cache.getOrTranscribe(TestWav.distinct(16, round), this::transcribe);
                    }
                    return null;
                }));
            }
            for (Future<?> racer : done) {
                racer.get();
            }
        }

        assertThat(upstreamCalls).hasValue(rounds);
    }

    @Test
    void aFailureReachesEveryWaiterButIsNeverCached() throws Exception {
        TranscriptCache cache = cache("whisper-1");
        for (Future<TranscriptCache.Lookup> answer : askTogether(cache, UPSTREAM_DOWN)) {
            assertThatThrownBy(answer::get).hasCauseInstanceOf(UpstreamUnavailableException.class);
        }

        assertThat(cache.getOrTranscribe(AUDIO, this::transcribe).cached()).isFalse();
        assertThat(upstreamCalls).hasValue(1);
    }

    @Test
    void entriesSurviveARestartAndAreServedWhileUpstreamIsDown() {
        cache("whisper-1").getOrTranscribe(AUDIO, this::transcribe);

        TranscriptCache.Lookup afterRestart = cache("whisper-1").getOrTranscribe(AUDIO, UPSTREAM_DOWN);

        assertThat(afterRestart.cached()).isTrue();
        assertThat(afterRestart.transcript()).isEqualTo(StubTranscriptionService.SPEECH);
    }

    @Test
    void differentAudioOrModelIsADifferentEntry() {
        cache("whisper-1").getOrTranscribe(AUDIO, this::transcribe);
        cache("whisper-1").getOrTranscribe(TestWav.distinct(1_600, 7), this::transcribe);
        cache("another-model").getOrTranscribe(AUDIO, this::transcribe);

        assertThat(upstreamCalls).hasValue(3);
    }

    @Test
    void aCorruptFileIsAMissThatGetsRewritten() throws Exception {
        cache("whisper-1").getOrTranscribe(AUDIO, this::transcribe);
        try (var entries = Files.list(folder)) {
            Files.writeString(entries.findFirst().orElseThrow(), "{half an entry");
        }

        assertThat(cache("whisper-1").getOrTranscribe(AUDIO, this::transcribe).cached()).isFalse();
        assertThat(cache("whisper-1").getOrTranscribe(AUDIO, UPSTREAM_DOWN).cached()).isTrue();
    }
}
