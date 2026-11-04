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
 * A spoken word as it should appear on screen, timed in media time.
 *
 * @param text    display text, with the punctuation and capitals of the transcript
 * @param startUs media time the word starts, in microseconds
 * @param endUs   media time the word ends, in microseconds
 */
public record TimedWord(String text, long startUs, long endUs) {

    /**
     * Midpoint of the word, used to decide which window owns it.
     *
     * @return media time halfway through the word
     */
    public long midpointUs() {
        return (startUs + endUs) / 2;
    }
}
