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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

/**
 * Brief guidelines 6 and 7: cues appear when spoken, stay 1–7 s, start new after natural pauses and sentence ends,
 * never overlap; plus timeline lookup by media time.
 */
class CueBuilderTest {

    // -= Helpers =-
    private static TimedWord word(String text, double startSeconds, double endSeconds) {
        return new TimedWord(text, Math.round(startSeconds * 1e6), Math.round(endSeconds * 1e6));
    }

    // -= Tests =-
    @Test
    void appearsWhenTheFirstWordIsSpokenAndLingersBriefly() {
        List<SubtitleCue> cues = CueBuilder.build(List.of(word("Hello", 2.0, 2.4), word("there.", 2.5, 3.6)));

        assertEquals(1, cues.size());
        assertEquals(2_000_000, cues.getFirst().startUs());
        assertEquals(3_900_000, cues.getFirst().endUs());
        assertEquals(List.of("Hello there."), cues.getFirst().lines());
    }

    @Test
    void aShortUtteranceStillStaysUpForOneSecond() {
        SubtitleCue cue = CueBuilder.build(List.of(word("Run!", 5.0, 5.2))).getFirst();

        assertEquals(1_000_000, cue.endUs() - cue.startUs());
    }

    @Test
    void aNaturalPauseStartsANewCueOnceTheCueHasBeenUpASecond() {
        List<SubtitleCue> cues = CueBuilder.build(List.of(word("I", 0.0, 0.4), word("know", 0.5, 1.1),
                word("we've", 1.9, 2.2), word("had", 2.3, 2.5)));

        assertEquals(2, cues.size());
        assertEquals(List.of("I know"), cues.get(0).lines());
        assertEquals(List.of("we've had"), cues.get(1).lines());
    }

    @Test
    void aSentenceEndStartsANewCueOnceTheCueHasBeenUpASecond() {
        List<SubtitleCue> cues = CueBuilder.build(List.of(word("Look", 0.0, 0.4), word("at", 0.5, 0.6),
                word("that.", 0.7, 1.2), word("You", 1.3, 1.5), word("can", 1.6, 1.8)));

        assertEquals(List.of("Look at that."), cues.get(0).lines());
        assertEquals(List.of("You can"), cues.get(1).lines());
    }

    @Test
    void quickShortSentencesAreKeptTogetherSoNothingFlashesBy() {
        List<SubtitleCue> cues = CueBuilder.build(List.of(word("Run!", 0.0, 0.3), word("Run!", 0.4, 0.7),
                word("Jump!", 0.8, 1.1)));

        assertEquals(List.of("Run! Run! Jump!"), cues.getFirst().lines());
    }

    @Test
    void aQuickListSharesOneCueInsteadOfFlashingPastWordByWord() {
        List<SubtitleCue> cues = CueBuilder.build(List.of(word("Ohio,", 0.0, 0.4), word("Nevada,", 1.1, 1.5),
                word("Maine", 2.2, 2.5), word("and", 2.6, 2.7), word("Kentucky.", 2.8, 3.3)));

        assertEquals(2, cues.size());
        assertEquals(List.of("Ohio, Nevada,"), cues.get(0).lines());
        assertTrue(cues.stream().allMatch(c -> c.endUs() - c.startUs() >= 1_000_000), "no cue under a second");
    }

    @Test
    void aFinalWordStretchedOverMusicDoesNotKeepTheCueUp() {
        SubtitleCue cue = CueBuilder.build(List.of(word("the", 0.0, 0.3), word("balance.", 0.4, 6.0))).getFirst();

        assertEquals(1_900_000, cue.endUs(), "1.2 s of the stretched word, then 0.3 s linger");
    }

    @Test
    void aFullCueSplitsAfterItsLastPunctuationRatherThanMidPhrase() {
        List<TimedWord> words = new ArrayList<>();
        String[] text = ("And a cast of thousands, in the movie event eighteen years in the making, with everyone "
                + "you know and love.").split(" ");
        for (int i = 0; i < text.length; i++) {
            words.add(word(text[i], i * 0.3, i * 0.3 + 0.25));
        }
        List<SubtitleCue> cues = CueBuilder.build(words);

        assertEquals(2, cues.size());
        assertTrue(String.join(" ", cues.get(0).lines()).endsWith("in the making,"), cues.toString());
        assertEquals("with everyone you know and love.", String.join(" ", cues.get(1).lines()));
    }

    @Test
    void aQuicklySpokenSentenceStillEndsItsCueWhenTheCueIsFull() {
        List<TimedWord> words = new ArrayList<>();
        String[] text = ("Here's the money shot. And a cast of thousands in the movie event eighteen years in the "
                + "making.").split(" ");
        for (int i = 0; i < text.length; i++) {
            words.add(word(text[i], i * 0.2, i * 0.2 + 0.15));
        }

        assertEquals("Here's the money shot.", String.join(" ", CueBuilder.build(words).getFirst().lines()));
    }

    @Test
    void noLineEverExceedsFortyTwoCharactersWhenEveryWordFits() {
        Random random = new Random(3011);
        for (int trial = 0; trial < 500; trial++) {
            List<TimedWord> words = new ArrayList<>();
            for (int i = 0; i < 30; i++) {
                words.add(word("x".repeat(1 + random.nextInt(14)), i * 0.2, i * 0.2 + 0.18));
            }
            for (SubtitleCue cue : CueBuilder.build(words)) {
                assertTrue(cue.lines().stream().allMatch(line -> line.length() <= 42), cue.lines().toString());
            }
        }
    }

    @Test
    void japaneseIsNotSpacedOutCharacterByCharacter() {
        List<SubtitleCue> cues = CueBuilder.build(List.of(word("とても", 0.0, 0.4), word("いい", 0.4, 0.6),
                word("天", 0.6, 0.8), word("気", 0.8, 1.0)));

        assertEquals(List.of("とてもいい天気"), cues.getFirst().lines());
    }

    @Test
    void cuesNeverOverlapAndNeverExceedSevenSeconds() {
        List<TimedWord> words = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            words.add(word("word" + i, i * 0.35, i * 0.35 + 0.3));
        }
        List<SubtitleCue> cues = CueBuilder.build(words);

        for (int i = 0; i < cues.size(); i++) {
            SubtitleCue cue = cues.get(i);
            assertTrue(cue.endUs() - cue.startUs() <= 7_000_000, "cue " + i + " longer than 7 s");
            assertTrue(cue.lines().size() <= 2, "cue " + i + " has more than two lines");
            if (i + 1 < cues.size()) {
                assertTrue(cue.endUs() <= cues.get(i + 1).startUs(), "cue " + i + " overlaps the next");
            }
        }
        assertEquals(60, cues.stream().mapToLong(c -> String.join(" ", c.lines()).split(" ").length).sum());
    }

    @Test
    void timelineFindsTheCueOnScreenAtAMediaTime() {
        SubtitleTimeline timeline = new SubtitleTimeline(CueBuilder.build(List.of(word("One.", 1.0, 1.5),
                word("Two.", 4.0, 4.5))));

        assertNull(timeline.cueAt(500_000));
        assertEquals(List.of("One."), timeline.cueAt(1_200_000).lines());
        assertNull(timeline.cueAt(3_000_000));
        assertEquals(List.of("Two."), timeline.cueAt(4_000_000).lines());
    }
}
