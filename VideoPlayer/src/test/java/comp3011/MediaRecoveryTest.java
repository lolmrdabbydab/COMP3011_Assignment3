/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
// Written by Claude to speed up the testing process
package comp3011;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Media loss: an unreadable or early end is an interruption, a real end is not, and a returning file resumes once.
 */
class MediaRecoveryTest {

    // -= Variables =-
    private static final long MINUTE_US = 60_000_000L;

    @TempDir
    Path folder;
    private final MediaRecovery recovery = new MediaRecovery(Runnable::run, Duration.ofMillis(10));
    private final AtomicInteger resumes = new AtomicInteger();
    private Path media;
    private File file;

    // -= Set-up =-
    @BeforeEach
    void openMedia() throws Exception {
        media = Files.write(folder.resolve("movie.mp4"), new byte[1_000]);
        file = media.toFile();
        recovery.opened(file);
    }

    @AfterEach
    void closeRecovery() {
        recovery.close();
    }

    // -= Tests =-
    @Test
    void aRealEndIsNotAnInterruption() {
        assertFalse(recovery.wasInterrupted(file, MINUTE_US - 500_000, MINUTE_US));
    }

    @Test
    void anEndWithTheFileGoneIsAnInterruptionEvenNearTheEnd() throws Exception {
        Files.delete(media);

        assertTrue(recovery.wasInterrupted(file, MINUTE_US, MINUTE_US));
    }

    @Test
    void anEarlyEndIsRetriedOnceThenAcceptedAsAShortFile() {
        assertTrue(recovery.wasInterrupted(file, 5_000_000, MINUTE_US));
        recovery.awaitReturn(file, 5_000_000, () -> { });

        assertFalse(recovery.wasInterrupted(file, 5_100_000, MINUTE_US));
        assertTrue(recovery.wasInterrupted(file, 20_000_000, MINUTE_US), "progress since then: a new interruption");
    }

    @Test
    void resumesOnceWhenTheSameFileReturnsButNotForADifferentFile() throws Exception {
        Files.delete(media);
        recovery.awaitReturn(file, 5_000_000, resumes::incrementAndGet);
        Thread.sleep(60);
        Files.write(media, new byte[10]);
        Thread.sleep(60);
        assertEquals(0, resumes.get(), "a different file at the same path");

        Files.write(media, new byte[1_000]);
        long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (resumes.get() == 0 && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        Thread.sleep(60);
        assertEquals(1, resumes.get());
    }

    @Test
    void cancellingMeansNoResume() throws Exception {
        recovery.awaitReturn(file, 5_000_000, resumes::incrementAndGet);
        recovery.cancel();
        Thread.sleep(80);

        assertEquals(0, resumes.get());
    }
}
