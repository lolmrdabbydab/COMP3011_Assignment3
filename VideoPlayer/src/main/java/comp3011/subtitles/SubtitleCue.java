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
 * One subtitle as shown on screen: one or two lines, visible over a span of media time.
 *
 * <p>Immutable and value-equal, so renderers can cache its rasterised image by the cue itself.
 *
 * @param startUs media time it appears, in microseconds
 * @param endUs   media time it disappears (exclusive)
 * @param lines   one or two lines of text
 */
public record SubtitleCue(long startUs, long endUs, List<String> lines) {

    /**
     * Copies the lines so the cue stays immutable.
     */
    public SubtitleCue {
        lines = List.copyOf(lines);
    }

    /**
     * Whether the cue is on screen at a media time.
     *
     * @param mediaUs media time in microseconds
     * @return true if {@code startUs <= mediaUs < endUs}
     */
    public boolean isShownAt(long mediaUs) {
        return mediaUs >= startUs && mediaUs < endUs;
    }
}
