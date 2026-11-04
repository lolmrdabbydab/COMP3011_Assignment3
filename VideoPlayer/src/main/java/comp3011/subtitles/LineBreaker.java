/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitles;

import java.util.Arrays;
import java.util.List;

/**
 * Splits subtitle text into at most two lines of at most 42 characters, breaking after punctuation where possible.
 *
 * <p>Preference order: one line if it fits; else two lines that both fit, breaking after punctuation, then the most
 * balanced; else (nothing fits) the most balanced split, letting a line exceed 42 characters (the renderer shrinks
 * text to the frame width); a single word too long for a line is hyphenated. Never a third line, never dropped text.
 * This follows S. Ratcliffe's fallback order from the course forum. Stateless and thread-safe.
 */
public final class LineBreaker {

    // -= Variables =-
    /** Maximum characters per line in the brief. */
    public static final int MAX_LINE_CHARS = 42;
    private static final String BREAK_AFTER = ",.;:!?…";
    private static final int NOT_PUNCTUATED_PENALTY = 1_000;
    private static final int OVERFLOW_PENALTY = 100_000;

    private LineBreaker() {
    }

    // -= Functions =-
    /**
     * Breaks text into one or two display lines.
     *
     * @param text subtitle text, words separated by single spaces
     * @return one or two lines
     */
    public static List<String> lines(String text) {
        String trimmed = text.strip();
        if (trimmed.length() <= MAX_LINE_CHARS) {
            return List.of(trimmed);
        }
        String[] words = trimmed.split(" ");
        if (words.length == 1) {
            return List.of(trimmed.substring(0, MAX_LINE_CHARS - 1) + "-", trimmed.substring(MAX_LINE_CHARS - 1));
        }
        int bestSplit = 1;
        int bestScore = Integer.MAX_VALUE;
        for (int split = 1; split < words.length; split++) {
            int score = score(join(words, 0, split), join(words, split, words.length));
            if (score < bestScore) {
                bestScore = score;
                bestSplit = split;
            }
        }
        return List.of(join(words, 0, bestSplit), join(words, bestSplit, words.length));
    }

    // Lower is better: fitting beats overflowing, punctuation beats none, then balance decides
    private static int score(String first, String second) {
        if (first.length() > MAX_LINE_CHARS || second.length() > MAX_LINE_CHARS) {
            return OVERFLOW_PENALTY + Math.max(first.length(), second.length());
        }
        boolean punctuated = BREAK_AFTER.indexOf(first.charAt(first.length() - 1)) >= 0;
        return (punctuated ? 0 : NOT_PUNCTUATED_PENALTY) + Math.abs(first.length() - second.length());
    }

    private static String join(String[] words, int from, int to) {
        return String.join(" ", Arrays.asList(words).subList(from, to));
    }
}
