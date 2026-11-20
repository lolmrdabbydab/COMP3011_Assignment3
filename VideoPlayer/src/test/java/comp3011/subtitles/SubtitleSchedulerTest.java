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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The scheduler's policy and lifecycle with real threads and stubbed audio/server ({@link StubWindowSource},
 * {@link StubTranscriptionClient}, injected per test): fetch order, seeking, privacy when off, retry and recovery,
 * the in-flight limit, and a shutdown that leaves no threads and ignores late results.
 */
class SubtitleSchedulerTest {

    // -= Variables =-
    private static final SubtitleScheduler.Settings FAST = new SubtitleScheduler.Settings(2, 2,
            Duration.ofMillis(20), Duration.ofMillis(80), Duration.ofMillis(200));

    private final StubTranscriptionClient client = new StubTranscriptionClient();
    private final List<SubtitleStatus> statuses = new CopyOnWriteArrayList<>();
    private SubtitleScheduler scheduler;

    @AfterEach
    void closeScheduler() {
        client.open();
        if (scheduler != null) {
            scheduler.close();
        }
    }

    private SubtitleScheduler start(StubWindowSource source, boolean enabled) {
        scheduler = new SubtitleScheduler(() -> source, client, statuses::add, FAST, enabled);
        return scheduler;
    }

    // Real threads: poll for the expected state instead of sleeping a guessed amount
    private static void await(String what, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Timed out waiting for: " + what);
            }
            Thread.sleep(5);
        }
    }

    private static boolean shows(SubtitleScheduler scheduler, int window) {
        SubtitleCue cue = scheduler.timeline().cueAt(window * StubWindowSource.WINDOW_US + 200_000);
        return cue != null && cue.lines().equals(List.of("w" + window + "."));
    }

    // -= Tests =-
    @Test
    void fetchesTheCurrentWindowFirstThenTheLookahead() throws Exception {
        start(new StubWindowSource(10, 0), true).playheadAt(0);

        await("windows 0-2 shown", () -> shows(scheduler, 0) && shows(scheduler, 1) && shows(scheduler, 2));
        assertEquals(List.of(0, 1, 2), client.requested.subList(0, 3).stream().sorted().toList());
        assertFalse(client.requested.contains(3), "only two windows of lookahead");
        await("status ready", () -> statuses.contains(SubtitleStatus.READY));
    }

    @Test
    void aSeekFetchesTheNewPositionNextAndSeekingBackFetchesNothingAgain() throws Exception {
        start(new StubWindowSource(20, 0), true).playheadAt(0);
        await("start windows shown", () -> shows(scheduler, 2));
        int before = client.requested.size();

        scheduler.playheadAt(10 * StubWindowSource.WINDOW_US + 5_000_000);
        await("seek target shown", () -> shows(scheduler, 10) && shows(scheduler, 12));
        assertEquals(10, client.requested.get(before), "the window under the new playhead goes first");

        int afterSeek = client.requested.size();
        scheduler.playheadAt(0);
        Thread.sleep(100);
        assertEquals(afterSeek, client.requested.size(), "already transcribed windows are not uploaded again");
    }

    @Test
    void nothingIsUploadedWhileSubtitlesAreOff() throws Exception {
        start(new StubWindowSource(5, 0), false).playheadAt(0);
        Thread.sleep(150);
        assertTrue(client.requested.isEmpty());
        assertEquals(List.of(SubtitleStatus.OFF), statuses);

        scheduler.setEnabled(true);
        await("first window shown after switching on", () -> shows(scheduler, 0));
    }

    @Test
    void anOutageIsRetriedWithBackoffThenRecovers() throws Exception {
        client.failNext(5);
        start(new StubWindowSource(3, 0), true).playheadAt(0);

        await("recovered", () -> shows(scheduler, 0) && shows(scheduler, 1) && shows(scheduler, 2));
        assertTrue(statuses.contains(SubtitleStatus.OFFLINE), "the outage was reported: " + statuses);
        assertEquals(SubtitleStatus.READY, statuses.getLast());
        assertTrue(client.requested.size() >= 8, "failed windows were retried: " + client.requested);
    }

    @Test
    void unreadableMediaIsRetriedOnATimerNotOncePerDisplayedFrame() throws Exception {
        StubWindowSource source = new StubWindowSource(5, Integer.MAX_VALUE);
        start(source, true);
        for (int frame = 0; frame < 100; frame++) {
            scheduler.playheadAt(frame * 41_708L);
            Thread.sleep(3);
        }

        assertTrue(source.readAttempts.get() <= 3, "read attempts in 0.3 s: " + source.readAttempts.get());
    }

    @Test
    void anOutageMessageDoesNotFlickerAwayDuringEachRetry() throws Exception {
        client.respondAfter(Duration.ofMillis(30));
        client.failNext(1_000);
        start(new StubWindowSource(1, 0), true).playheadAt(0);
        await("several rounds of retries", () -> client.requested.size() >= 10);

        List<SubtitleStatus> seen = List.copyOf(statuses);
        int reported = 0;
        while (reported < seen.size() && seen.get(reported) == SubtitleStatus.LOADING) {
            reported++;
        }
        assertTrue(reported < seen.size(), "the outage was reported: " + seen);
        assertFalse(seen.subList(reported, seen.size()).contains(SubtitleStatus.LOADING), "flickered: " + seen);
    }

    @Test
    void theFirstSuccessRetriesEveryWindowWaitingOutTheOutage() throws Exception {
        SubtitleScheduler.Settings slowRetries = new SubtitleScheduler.Settings(2, 2,
                Duration.ofSeconds(20), Duration.ofSeconds(20), Duration.ofSeconds(20));
        client.failNext(2);
        StubWindowSource source = new StubWindowSource(3, 0);
        scheduler = new SubtitleScheduler(() -> source, client, statuses::add, slowRetries, true);

        await("failed windows fetched long before their 20 s delay", () -> shows(scheduler, 0) && shows(scheduler, 1));
    }

    @Test
    void aCacheHitDuringAnOutageDoesNotClaimTheServiceIsBack() throws Exception {
        client.serveFromCache(0);
        client.failNext(1_000);
        start(new StubWindowSource(3, 0), true).playheadAt(0);
        await("cached window shown", () -> shows(scheduler, 0));
        Thread.sleep(150);

        assertFalse(statuses.contains(SubtitleStatus.READY), "claimed recovery: " + statuses);
        assertEquals(SubtitleStatus.RETRYING, statuses.getLast());
    }

    @Test
    void neverMoreUploadsInFlightThanAllowed() throws Exception {
        client.respondAfter(Duration.ofMillis(30));
        start(new StubWindowSource(30, 0), true);
        for (int window = 0; window < 30; window += 3) {
            scheduler.playheadAt(window * StubWindowSource.WINDOW_US);
            Thread.sleep(10);
        }
        await("last seek target shown", () -> shows(scheduler, 27));

        assertTrue(client.peakInProgress.get() <= 2, "peak in flight " + client.peakInProgress.get());
    }

    @Test
    void unreadableMediaIsReportedAndPicksUpWhenItReturns() throws Exception {
        start(new StubWindowSource(3, 3), true).playheadAt(0);

        await("recovered after the drive returns", () -> shows(scheduler, 0));
        assertTrue(statuses.contains(SubtitleStatus.MEDIA_UNAVAILABLE), "loss was reported: " + statuses);
    }

    @Test
    void closeStopsEveryThreadClosesTheDecoderOnItsOwnThreadAndIgnoresLateResults() throws Exception {
        StubWindowSource source = new StubWindowSource(5, 0);
        client.holdUntilOpened();
        start(source, true).playheadAt(0);
        await("an upload in flight", () -> !client.requested.isEmpty());

        scheduler.close();
        client.open();
        Thread.sleep(100);

        assertTrue(source.closed.get());
        assertNotNull(source.lastThreadName);
        assertTrue(source.lastThreadName.startsWith("subtitle-scheduler"), "closed on " + source.lastThreadName);
        assertTrue(scheduler.timeline().cues().isEmpty(), "a result arriving after close is ignored");
        assertFalse(Thread.getAllStackTraces().keySet().stream()
                .anyMatch(t -> t.isAlive() && t.getName().startsWith("subtitle-")), "subtitle threads still alive");
    }
}
