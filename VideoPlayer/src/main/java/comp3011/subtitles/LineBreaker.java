/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitles;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits subtitle text into at most two lines of at most 42 characters, breaking after punctuation where possible.
 *
 * <p>Preference order: one line if it fits; else two lines that both fit, breaking after punctuation, then the most
 * balanced; else (nothing fits) the most balanced split, letting a line exceed 42 characters (the renderer shrinks
 * text to the frame width); a single word too long for a line is hyphenated. Never a third line, never dropped text.
 * Text written without spaces (Japanese, Chinese) may break between characters, but never before closing punctuation.
 * This follows S. Ratcliffe's fallback order from the course forum. Stateless and thread-safe.
 */
public final class LineBreaker {

    // -= Variables =-
    /** Maximum characters per line in the brief. */
    public static final int MAX_LINE_CHARS = 42;
    private static final String BREAK_AFTER = ",.;:!?…、。，．！？：；";
    private static final String NEVER_STARTS_A_LINE = BREAK_AFTER + ")]}」』）】ー";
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
        List<Integer> breaks = breakPoints(trimmed);
        if (breaks.isEmpty()) {
            return List.of(trimmed.substring(0, MAX_LINE_CHARS - 1) + "-", trimmed.substring(MAX_LINE_CHARS - 1));
        }
        int bestBreak = breaks.getFirst();
        int bestScore = Integer.MAX_VALUE;
        for (int at : breaks) {
            int score = score(trimmed.substring(0, at).stripTrailing(), trimmed.substring(at).stripLeading());
            if (score < bestScore) {
                bestScore = score;
                bestBreak = at;
            }
        }
        return List.of(trimmed.substring(0, bestBreak).stripTrailing(), trimmed.substring(bestBreak).stripLeading());
    }

    // At spaces, plus between characters of scripts written without them
    private static List<Integer> breakPoints(String text) {
        List<Integer> points = new ArrayList<>();
        for (int at = Character.charCount(text.codePointAt(0)); at < text.length();) {
            int before = text.codePointBefore(at);
            int here = text.codePointAt(at);
            boolean unspaced = before != ' ' && NEVER_STARTS_A_LINE.indexOf(here) < 0
                    && (WordSpacing.isUnspaced(before) || WordSpacing.isUnspaced(here));
            if (here == ' ' || unspaced) {
                points.add(at);
            }
            at += Character.charCount(here);
        }
        return points;
    }

    /**
     * Whether text can be shown as one or two lines without any line exceeding 42 characters; a character budget
     * alone can't tell, because breaks only fall between words.
     *
     * @param text subtitle text, words separated by single spaces
     * @return true if every line fits
     */
    static boolean fitsOnTwoLines(String text) {
        return lines(text).stream().allMatch(line -> line.length() <= MAX_LINE_CHARS);
    }

    // Lower is better: fitting beats overflowing, punctuation beats none, then balance decides
    private static int score(String first, String second) {
        if (first.length() > MAX_LINE_CHARS || second.length() > MAX_LINE_CHARS) {
            return OVERFLOW_PENALTY + Math.max(first.length(), second.length());
        }
        boolean punctuated = BREAK_AFTER.indexOf(first.charAt(first.length() - 1)) >= 0;
        return (punctuated ? 0 : NOT_PUNCTUATED_PENALTY) + Math.abs(first.length() - second.length());
    }
}
