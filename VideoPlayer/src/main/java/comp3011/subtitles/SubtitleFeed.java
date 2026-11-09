/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitles;

/**
 * What a subtitle renderer needs each frame: whether subtitles are on, and the cue for a media time.
 *
 * <p>Implementations must be safe to call from any thread at any rate, without blocking: frame workers call it once
 * per frame.
 */
public interface SubtitleFeed {

    /**
     * Whether subtitles are switched on right now.
     *
     * @return true if subtitles should be drawn
     */
    boolean isShowing();

    /**
     * The cue on screen at a media time, if one is known yet.
     *
     * @param mediaUs media time in microseconds
     * @return the cue, or null
     */
    SubtitleCue cueAt(long mediaUs);
}
