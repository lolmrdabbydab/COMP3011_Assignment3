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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.sun.net.httpserver.HttpServer;

/**
 * Failures other than an outage, over real HTTP and real threads: only a refused key blames the key, a window with no
 * sound is never uploaded, and an unexpected error can't take an upload slot away for good.
 */
class SubtitleFailureTest {

    // -= Variables =-
    private static final int ONE_SECOND_WAV = 44 + 32_000;
    private static final URI NOBODY_LISTENING = URI.create("http://127.0.0.1:9/api/v1/subtitles");

    // -= Helpers =-
    private static AudioWindow window(int wavBytes) {
        return new AudioWindow(0, 0, 12_000_000, 0, new byte[wavBytes]);
    }

    private static RuntimeException failureFor(int status, String body) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(status, body.length());
            exchange.getResponseBody().write(body.getBytes());
            exchange.close();
        });
        server.start();
        try {
            HttpSubtitleClient client = new HttpSubtitleClient(
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/"));
            return assertThrows(RuntimeException.class, () -> client.transcribe(window(ONE_SECOND_WAV)));
        } finally {
            server.stop(0);
        }
    }

    // -= Tests =-
    @Test
    void aRefusedKeyIsReportedAsRejected() throws Exception {
        assertInstanceOf(SubtitlesRejectedException.class, failureFor(502, "{}"));
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 404, 413, 422})
    void otherRefusalsDoNotBlameTheKey(int status) throws Exception {
        assertFalse(failureFor(status, "{}") instanceof SubtitlesRejectedException, "HTTP " + status);
    }

    @Test
    void anUnreadableAnswerDoesNotBlameTheKey() throws Exception {
        assertFalse(failureFor(200, "not json") instanceof SubtitlesRejectedException);
    }

    @Test
    void aStalledAnswerTimesOutEvenAfterItsHeadersArrived() throws Exception {
        CountDownLatch finished = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, 100);
            exchange.getResponseBody().flush();
            try {
                finished.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.start();
        try {
            HttpSubtitleClient client = new HttpSubtitleClient(
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/"), Duration.ofMillis(400));
            long startNs = System.nanoTime();

            assertThrows(SubtitlesUnavailableException.class, () -> client.transcribe(window(ONE_SECOND_WAV)));
            assertTrue(System.nanoTime() - startNs < Duration.ofSeconds(3).toNanos(), "waited for the stalled body");
        } finally {
            finished.countDown();
            server.stop(0);
        }
    }

    @Test
    void aWindowWithoutSoundIsAnsweredWithoutUploading() {
        WindowTranscript transcript = new HttpSubtitleClient(NOBODY_LISTENING).transcribe(window(44));

        assertTrue(transcript.words().isEmpty());
    }

    @Test
    void soundThatCannotBeDecodedDoesNotBlameTheDrive(@TempDir Path folder) throws Exception {
        Path media = Files.write(folder.resolve("damaged.mp4"), new byte[4_096]);
        List<SubtitleStatus> statuses = new CopyOnWriteArrayList<>();

        try (SubtitleScheduler scheduler = new SubtitleScheduler(() -> new AudioWindowReader(media.toFile()),
                new StubTranscriptionClient(), statuses::add, SubtitleScheduler.Settings.DEFAULTS, true)) {
            scheduler.playheadAt(0);
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (statuses.stream().allMatch(status -> status == SubtitleStatus.LOADING)
                    && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertFalse(statuses.isEmpty(), "nothing was reported");
            assertFalse(statuses.contains(SubtitleStatus.MEDIA_UNAVAILABLE), "blamed the drive: " + statuses);
        }
    }

    @Test
    void anUnexpectedErrorDoesNotLoseTheUploadSlot() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        TranscriptionClient failsTwiceStub = window -> {
            if (calls.incrementAndGet() <= 2) {
                throw new AssertionError("simulated unexpected error");
            }
            return new WindowTranscript(window.index(), List.of(), false);
        };
        SubtitleScheduler.Settings fast = new SubtitleScheduler.Settings(2, 2,
                Duration.ofMillis(20), Duration.ofMillis(80), Duration.ofMillis(100));

        try (SubtitleScheduler scheduler = new SubtitleScheduler(() -> new StubWindowSource(5, 0), failsTwiceStub,
                status -> { }, fast, true)) {
            scheduler.playheadAt(0);
            long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
            while (calls.get() < 3 && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertTrue(calls.get() >= 3, "uploads stopped after " + calls.get() + " calls");
        }
    }
}
