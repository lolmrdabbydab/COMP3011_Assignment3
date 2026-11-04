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
 * Groups timed words into on-screen subtitle cues following the brief's timing guidelines.
 *
 * <p>A new cue starts after a natural pause (0.6 s or more) once the current cue has been up for 1 s, after any pause
 * of 1.5 s, after a sentence end once the cue has been up for 1 s, or when adding a word would exceed two
 * 42-character lines or 7 s on screen; so quick lists ("Ohio, Nevada, ...") share one readable cue. When a cue is
 * full, it is split after its last punctuation mark if the first part was spoken over at least 0.5 s, so text breaks
 * at phrase boundaries rather than mid-phrase (a cue shorter than 1 s beats a mid-phrase cut, per S. Ratcliffe's
 * fallback order). A word's timing
 * counts for at most 1.2 s, because the service stretches a final word over the music that follows it. Each cue
 * appears when its first word is spoken and stays until 0.3 s after its last word, held for at least 1 s and at most
 * 7 s, but always ends before the next cue starts (a cue may then be shorter than 1 s rather than overlap or drop
 * text). Guidelines simplified from the Netflix/DCMP timed-text guides cited in the brief. Stateless and thread-safe.
 */
public final class CueBuilder {

    // -= Variables =-
    static final long PAUSE_BREAK_US = 600_000L;
    static final long LONG_PAUSE_US = 1_500_000L;
    static final long MAX_WORD_US = 1_200_000L;
    static final long MIN_SPLIT_US = 500_000L;
    static final long MIN_DISPLAY_US = 1_000_000L;
    static final long MAX_DISPLAY_US = 7_000_000L;
    static final long LINGER_US = 300_000L;
    static final long GAP_BEFORE_NEXT_US = 40_000L;
    static final int MAX_CUE_CHARS = 2 * LineBreaker.MAX_LINE_CHARS;
    private static final String SENTENCE_END = ".!?…";
    private static final String PHRASE_END = ",;:.!?…";

    private enum Break { NONE, NATURAL, FULL }

    private CueBuilder() {
    }

    // -= Functions =-
    /**
     * Builds cues from words in media-time order.
     *
     * @param words display words, sorted by start time
     * @return cues sorted by start time, never overlapping
     */
    public static List<SubtitleCue> build(List<TimedWord> words) {
        List<List<TimedWord>> phrases = phrases(words);
        List<SubtitleCue> cues = new ArrayList<>(phrases.size());
        for (int i = 0; i < phrases.size(); i++) {
            List<TimedWord> phrase = phrases.get(i);
            long start = phrase.getFirst().startUs();
            long end = Math.min(Math.max(spokenEnd(phrase.getLast()) + LINGER_US, start + MIN_DISPLAY_US),
                    start + MAX_DISPLAY_US);
            if (i + 1 < phrases.size()) {
                end = Math.min(end, phrases.get(i + 1).getFirst().startUs() - GAP_BEFORE_NEXT_US);
            }
            cues.add(new SubtitleCue(start, Math.max(end, start + 1), LineBreaker.lines(text(phrase))));
        }
        return cues;
    }

    private static List<List<TimedWord>> phrases(List<TimedWord> words) {
        List<List<TimedWord>> phrases = new ArrayList<>();
        List<TimedWord> current = new ArrayList<>();
        for (TimedWord word : words) {
            Break reason = current.isEmpty() ? Break.NONE : breakBefore(current, word);
            if (reason == Break.FULL) {
                int split = lastPhraseBoundary(current);
                if (split > 0) {
                    phrases.add(new ArrayList<>(current.subList(0, split)));
                    current = new ArrayList<>(current.subList(split, current.size()));
                    reason = breakBefore(current, word);
                }
            }
            if (reason != Break.NONE) {
                phrases.add(current);
                current = new ArrayList<>();
            }
            current.add(word);
        }
        if (!current.isEmpty()) {
            phrases.add(current);
        }
        return phrases;
    }

    // NATURAL: pause or sentence end; FULL: the next word would overflow the lines or the 7 s limit
    private static Break breakBefore(List<TimedWord> current, TimedWord next) {
        TimedWord previous = current.getLast();
        long cueStart = current.getFirst().startUs();
        long gap = next.startUs() - spokenEnd(previous);
        boolean upLongEnough = spokenEnd(previous) - cueStart >= MIN_DISPLAY_US;
        boolean pause = gap >= LONG_PAUSE_US || (gap >= PAUSE_BREAK_US && upLongEnough);
        boolean sentenceDone = endsWith(previous.text(), SENTENCE_END) && upLongEnough;
        if (pause || sentenceDone) {
            return Break.NATURAL;
        }
        boolean tooLong = text(current).length() + 1 + next.text().length() > MAX_CUE_CHARS;
        boolean tooSlow = spokenEnd(next) + LINGER_US - cueStart > MAX_DISPLAY_US;
        return tooLong || tooSlow ? Break.FULL : Break.NONE;
    }

    // Latest split after punctuation whose first part was spoken over at least 0.5 s; 0 if none
    private static int lastPhraseBoundary(List<TimedWord> current) {
        long cueStart = current.getFirst().startUs();
        for (int split = current.size() - 1; split > 0; split--) {
            TimedWord last = current.get(split - 1);
            if (endsWith(last.text(), PHRASE_END) && spokenEnd(last) - cueStart >= MIN_SPLIT_US) {
                return split;
            }
        }
        return 0;
    }

    // Caps a word stretched over following music or silence
    private static long spokenEnd(TimedWord word) {
        return Math.min(word.endUs(), word.startUs() + MAX_WORD_US);
    }

    // Closing quotes or brackets after the punctuation mark still count
    private static boolean endsWith(String word, String marks) {
        String stripped = word.replaceAll("[\"'”’)\\]]+$", "");
        return !stripped.isEmpty() && marks.indexOf(stripped.charAt(stripped.length() - 1)) >= 0;
    }

    private static String text(List<TimedWord> phrase) {
        StringBuilder text = new StringBuilder();
        for (TimedWord word : phrase) {
            if (!text.isEmpty()) {
                text.append(' ');
            }
            text.append(word.text());
        }
        return text.toString();
    }
}
