/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitles;

import java.util.List;

/**
 * An immutable snapshot of every subtitle cue known so far, looked up by media time.
 *
 * <p>Thread-safety by immutability: the scheduler builds a new timeline whenever a window arrives and publishes it
 * through a {@code volatile} field; frame workers and the JavaFX thread read whichever snapshot is current without
 * locking, and a snapshot never changes underneath them. Lookup is a binary search, so it is cheap per frame.
 */
public final class SubtitleTimeline {

    // -= Variables =-
    /** A timeline with no cues, used before anything has been transcribed. */
    public static final SubtitleTimeline EMPTY = new SubtitleTimeline(List.of());

    private final List<SubtitleCue> cues;

    // -= Constructors =-
    /**
     * Creates a timeline.
     *
     * @param cues cues sorted by start time and not overlapping (as {@link CueBuilder} produces)
     */
    public SubtitleTimeline(List<SubtitleCue> cues) {
        this.cues = List.copyOf(cues);
    }

    // -= Functions =-
    /**
     * Finds the cue on screen at a media time.
     *
     * @param mediaUs media time in microseconds
     * @return the cue shown then, or null if none
     */
    public SubtitleCue cueAt(long mediaUs) {
        int low = 0;
        int high = cues.size() - 1;
        int candidate = -1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            if (cues.get(middle).startUs() <= mediaUs) {
                candidate = middle;
                low = middle + 1;
            } else {
                high = middle - 1;
            }
        }
        return candidate >= 0 && cues.get(candidate).isShownAt(mediaUs) ? cues.get(candidate) : null;
    }

    /**
     * All cues, in order.
     *
     * @return an unmodifiable list
     */
    public List<SubtitleCue> cues() {
        return cues;
    }
}
