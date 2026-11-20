/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011;

import java.io.File;
import java.time.Duration;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Tells a lost media file from a finished one, and watches for a lost file to come back.
 *
 * <p>Needed because a removed drive is not an error to FFmpeg: both engines just report end of file (measured). An end
 * is therefore an interruption when the file can't be read, or when it comes well before the known duration. A file
 * that ends early a second time at the same position is accepted as really being that short.
 *
 * <p>Threads: public methods run on the user interface thread. One {@code media-watch} executor thread polls the file,
 * so a slow or dead drive never blocks the window, and posts the return back through the user interface executor. A
 * {@code volatile} watch number makes a cancelled or superseded watch's late result harmless, which is also why
 * {@link #close()} interrupts the watcher without waiting for it: a dead drive must not hold up the player's exit.
 */
public final class MediaRecovery implements AutoCloseable {

    // -= Variables =-
    static final Duration POLL_INTERVAL = Duration.ofSeconds(1);
    static final long END_TOLERANCE_US = 2_000_000L;
    private static final long PROGRESS_US = 500_000L;
    private static final long UNKNOWN = -1;

    private final Executor userInterface;
    private final Duration pollInterval;
    private final ScheduledExecutorService watcher =
            Executors.newSingleThreadScheduledExecutor(new NamedThreadFactory("media-watch"));

    // Written only on the user interface thread, read by the watcher
    private volatile long watchNumber;
    // User interface thread only
    private boolean waiting;
    private long expectedBytes = UNKNOWN;
    private long lastInterruptionUs = UNKNOWN;

    // -= Constructors =-
    /**
     * Creates the recovery helper.
     *
     * @param userInterface runs tasks on the user interface thread
     */
    public MediaRecovery(Executor userInterface) {
        this(userInterface, POLL_INTERVAL);
    }

    // Seam for tests: a short interval keeps them fast
    MediaRecovery(Executor userInterface, Duration pollInterval) {
        this.userInterface = userInterface;
        this.pollInterval = pollInterval;
    }

    // -= Functions =-
    /**
     * Remembers what the media looked like when it opened, so another file at the same path isn't mistaken for it.
     *
     * @param media the file just opened
     */
    public void opened(File media) {
        expectedBytes = media.length();
    }

    /**
     * Whether the media is readable and still the size it was when opened.
     *
     * @param media the media file
     * @return false if it has gone or been replaced
     */
    public boolean isIntact(File media) {
        return isIntact(media, expectedBytes);
    }

    /**
     * Decides whether an end of file was really the media being lost.
     *
     * @param media      the media file
     * @param positionUs where playback had got to
     * @param durationUs the media's duration, or a non-positive value if unknown
     * @return true to wait and resume, false if playback has finished
     */
    public boolean wasInterrupted(File media, long positionUs, long durationUs) {
        if (!isIntact(media)) {
            return true;
        }
        if (durationUs <= 0 || positionUs >= durationUs - END_TOLERANCE_US) {
            return false;
        }
        return lastInterruptionUs == UNKNOWN || Math.abs(positionUs - lastInterruptionUs) > PROGRESS_US;
    }

    /**
     * Polls until the media is back, then runs {@code resume} once on the user interface thread.
     *
     * @param media      the lost file
     * @param positionUs where playback was interrupted
     * @param resume     reopens playback
     */
    public void awaitReturn(File media, long positionUs, Runnable resume) {
        waiting = true;
        lastInterruptionUs = positionUs;
        schedulePoll(media, expectedBytes, ++watchNumber, resume);
    }

    /**
     * Whether playback is waiting for the media to return.
     *
     * @return true while waiting
     */
    public boolean isWaiting() {
        return waiting;
    }

    /**
     * Stops waiting without resuming.
     */
    public void cancel() {
        waiting = false;
        watchNumber++;
    }

    /**
     * Stops waiting and ends the watcher thread; safe to call more than once.
     */
    @Override
    public void close() {
        cancel();
        watcher.shutdownNow();
    }

    private void schedulePoll(File media, long bytes, long number, Runnable resume) {
        try {
            watcher.schedule(() -> poll(media, bytes, number, resume), pollInterval.toMillis(), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException closed) {
            // Closed while polling: the player is exiting, so there is nothing left to resume
        }
    }

    private void poll(File media, long bytes, long number, Runnable resume) {
        if (number != watchNumber) {
            return;
        }
        if (isIntact(media, bytes)) {
            userInterface.execute(() -> mediaReturned(number, resume));
        } else {
            schedulePoll(media, bytes, number, resume);
        }
    }

    private void mediaReturned(long number, Runnable resume) {
        if (number == watchNumber) {
            waiting = false;
            resume.run();
        }
    }

    private static boolean isIntact(File media, long bytes) {
        return media.canRead() && (bytes == UNKNOWN || media.length() == bytes);
    }
}
