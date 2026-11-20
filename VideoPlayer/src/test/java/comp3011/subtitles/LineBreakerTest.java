/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
// Written by Claude to speed up the testing process
package comp3011.subtitles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Brief guidelines 4, 5 and 8: at most 42 characters per line, at most two lines (one when possible), breaking after
 * punctuation where possible, and never losing text.
 */
class LineBreakerTest {

    @Test
    void shortTextStaysOnOneLine() {
        String text = "Run! Run! Jump! Jump! Rest! Rest!";
        assertEquals(List.of(text), LineBreaker.lines(text));
    }

    @Test
    void exactlyFortyTwoCharactersIsStillOneLine() {
        String text = "a".repeat(20) + " " + "b".repeat(21);
        assertEquals(1, LineBreaker.lines(text).size());
    }

    @Test
    void breaksAfterPunctuationWhenBothLinesFitEvenIfLessBalanced() {
        assertEquals(List.of("Hello Homer,", "it's time to save the town of Springfield."),
                LineBreaker.lines("Hello Homer, it's time to save the town of Springfield."));
    }

    @Test
    void aPunctuationBreakThatWouldOverflowIsNotUsed() {
        List<String> lines = LineBreaker.lines(
                "I know we've had a rough day, but I'm sure we can put all that behind us.");

        assertEquals(2, lines.size());
        assertTrue(lines.stream().allMatch(line -> line.length() <= 42), lines.toString());
    }

    @Test
    void withoutPunctuationTheMostBalancedFittingSplitWins() {
        List<String> lines = LineBreaker.lines("you can see the four states that border Springfield from here");

        assertEquals(2, lines.size());
        assertTrue(lines.stream().allMatch(line -> line.length() <= 42), lines.toString());
        assertTrue(Math.abs(lines.get(0).length() - lines.get(1).length()) <= 10, lines.toString());
    }

    @Test
    void neverMoreThanTwoLinesAndNoTextLost() {
        String text = "This sentence is far too long to fit into two forty-two character lines without breaking "
                + "the rules somewhere along the way";
        List<String> lines = LineBreaker.lines(text);

        assertEquals(2, lines.size());
        assertEquals(text, String.join(" ", lines));
    }

    @Test
    void textWrittenWithoutSpacesBreaksBetweenCharactersButNeverBeforePunctuation() {
        String text = "今日はとてもいい天気ですね。".repeat(4);
        List<String> lines = LineBreaker.lines(text);

        assertEquals(2, lines.size());
        assertEquals(text, lines.get(0) + lines.get(1));
        assertTrue(lines.get(0).endsWith("。") && lines.get(0).length() <= 42, lines.toString());
    }

    @Test
    void aSingleOverlongWordIsHyphenated() {
        String word = "Supercalifragilisticexpialidocious-and-then-some";
        List<String> lines = LineBreaker.lines(word);

        assertEquals(2, lines.size());
        assertTrue(lines.get(0).endsWith("-") && lines.get(0).length() == 42, lines.toString());
        assertEquals(word, lines.get(0).substring(0, 41) + lines.get(1));
    }
}
