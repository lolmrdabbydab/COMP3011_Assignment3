/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitles;

import java.lang.Character.UnicodeBlock;
import java.lang.Character.UnicodeScript;

/**
 * Where words are separated by spaces and where they aren't: whisper returns Japanese and Chinese as separate words,
 * but both are written without spaces and may break between characters. Stateless and thread-safe.
 */
final class WordSpacing {

    private WordSpacing() {
    }

    // -= Functions =-
    /**
     * Joins the next word onto text, with a space only where the script uses one.
     *
     * @param text text so far
     * @param word the word to add
     * @return the joined text
     */
    static String join(String text, String word) {
        if (text.isEmpty() || word.isEmpty()) {
            return text + word;
        }
        boolean unspaced = isUnspaced(text.codePointBefore(text.length())) || isUnspaced(word.codePointAt(0));
        return unspaced ? text + word : text + " " + word;
    }

    /**
     * Whether a character belongs to a script written without spaces (Han, kana, and their full-width punctuation).
     *
     * @param codePoint the character
     * @return true if no space belongs beside it
     */
    static boolean isUnspaced(int codePoint) {
        UnicodeScript script = UnicodeScript.of(codePoint);
        UnicodeBlock block = UnicodeBlock.of(codePoint);
        return script == UnicodeScript.HAN || script == UnicodeScript.HIRAGANA || script == UnicodeScript.KATAKANA
                || block == UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION
                || block == UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS;
    }
}
