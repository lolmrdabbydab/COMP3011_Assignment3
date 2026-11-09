/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitles;

import java.io.File;
import java.util.function.Consumer;

/**
 * The player's subtitle state: the on/off switch, and the {@link SubtitleScheduler} for the media being played.
 *
 * <p>Threads: every method except {@link #isShowing()} and {@link #cueAt(long)} is called on the JavaFX thread, the
 * single writer of both fields. Frame workers read them through the {@link SubtitleFeed} methods; both fields are
 * {@code volatile}, so a toggle or a newly opened scheduler is seen by the very next frame processed. The scheduler is
 * kept for as long as the same file is played (restarts after the end, stop or an error reuse its transcribed
 * windows) and closed when a different file is opened or the player shuts down.
 */
public final class SubtitlePlayback implements SubtitleFeed {

    // -= Variables =-
    private final TranscriptionClient client;
    private final Consumer<SubtitleStatus> statusListener;
    private final SubtitleScheduler.Settings settings;

    private volatile boolean enabled;
    private volatile SubtitleScheduler scheduler;
    // JavaFX thread only
    private File media;

    // -= Constructors =-
    /**
     * Creates the subtitle state; nothing is fetched until a file is opened.
     *
     * @param client         uploads audio windows to the subtitle service
     * @param enabled        whether subtitles start switched on
     * @param statusListener told about status changes, on a background thread
     * @param settings       scheduler tuning
     */
    public SubtitlePlayback(TranscriptionClient client, boolean enabled, Consumer<SubtitleStatus> statusListener,
            SubtitleScheduler.Settings settings) {
        this.client = client;
        this.enabled = enabled;
        this.statusListener = statusListener;
        this.settings = settings;
    }

    // -= Functions (JavaFX thread) =-
    /**
     * Starts fetching subtitles for a file, unless they are already being fetched for it.
     *
     * @param file the media file being played
     */
    public void open(File file) {
        if (scheduler != null && file.equals(media)) {
            return;
        }
        close();
        media = file;
        scheduler = new SubtitleScheduler(() -> new AudioWindowReader(file), client, statusListener, settings, enabled);
    }

    /**
     * Switches subtitles on or off; drawing stops or starts with the next frame processed.
     *
     * @param on true to show subtitles
     */
    public void setEnabled(boolean on) {
        enabled = on;
        SubtitleScheduler current = scheduler;
        if (current != null) {
            current.setEnabled(on);
        }
    }

    /**
     * Whether subtitles are switched on.
     *
     * @return the switch state
     */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Reports the media time now on screen, so the scheduler fetches around it.
     *
     * @param mediaUs media time in microseconds
     */
    public void playheadAt(long mediaUs) {
        SubtitleScheduler current = scheduler;
        if (current != null) {
            current.playheadAt(mediaUs);
        }
    }

    /**
     * Stops fetching and releases the scheduler's threads.
     */
    public void close() {
        SubtitleScheduler current = scheduler;
        scheduler = null;
        media = null;
        if (current != null) {
            current.close();
        }
    }

    // -= Functions (any thread) =-
    @Override
    public boolean isShowing() {
        return enabled;
    }

    @Override
    public SubtitleCue cueAt(long mediaUs) {
        SubtitleScheduler current = scheduler;
        return current == null ? null : current.timeline().cueAt(mediaUs);
    }
}
