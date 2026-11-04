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
import java.util.Locale;

/**
 * Restores punctuation and capitals to word timings, which whisper-1 returns bare (measured: words carry no
 * punctuation, segment text does).
 *
 * <p>Walks the segment text's whitespace tokens alongside the words, matching on letters and digits only; a matched
 * token (e.g. {@code "Run!"}) replaces the bare word. Unmatched words keep their bare text, so no spoken word is ever
 * dropped. Stateless and thread-safe.
 */
public final class PunctuationAligner {

    // -= Variables =-
    private static final int LOOKAHEAD_TOKENS = 3;

    private PunctuationAligner() {
    }

    // -= Functions =-
    /**
     * Gives each word its punctuated form from the segment text.
     *
     * @param segmentText all segment texts of one transcript, in order, joined by spaces
     * @param words       bare words in order
     * @return display text per word, same length and order as {@code words}
     */
    public static List<String> punctuate(String segmentText, List<String> words) {
        String[] tokens = segmentText.strip().split("\\s+");
        List<String> display = new ArrayList<>(words.size());
        int next = 0;
        for (String word : words) {
            String key = normalise(word);
            int match = -1;
            for (int t = next; t < Math.min(tokens.length, next + LOOKAHEAD_TOKENS); t++) {
                if (!key.isEmpty() && normalise(tokens[t]).equals(key)) {
                    match = t;
                    break;
                }
            }
            if (match >= 0) {
                display.add(tokens[match]);
                next = match + 1;
            } else {
                display.add(word.strip());
            }
        }
        return display;
    }

    // Letters & digits in any script, lower-cased, so "Run!" matches "run" and "I'm" matches "Im"
    static String normalise(String text) {
        return text.replaceAll("[^\\p{L}\\p{N}]", "").toLowerCase(Locale.ROOT);
    }
}
