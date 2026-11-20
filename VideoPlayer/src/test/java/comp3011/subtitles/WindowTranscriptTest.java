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

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Server answer → media-time words: punctuation restored from segment text, times shifted by the window's start,
 * and only words owned by the window's core kept (no duplicates across overlapping windows).
 */
class WindowTranscriptTest {

    @Test
    void punctuationAndCapitalsComeFromTheSegmentText() {
        List<String> display = PunctuationAligner.punctuate(" Run! Run! I know we've had a rough day, ",
                List.of("run", "Run", "I", "know", "we've", "had", "a", "rough", "day"));

        assertEquals(List.of("Run!", "Run!", "I", "know", "we've", "had", "a", "rough", "day,"), display);
    }

    @Test
    void wordsMissingFromTheSegmentTextKeepTheirBareForm() {
        assertEquals(List.of("Hello", "mystery", "world."),
                PunctuationAligner.punctuate("Hello world.", List.of("Hello", "mystery", "world")));
    }

    @Test
    void blankWordsAreDropped() {
        AudioWindow window = new AudioWindow(0, 0, 12_000_000, 0, new byte[0]);
        SubtitleResponse response = new SubtitleResponse(12.0, false,
                List.of(new SubtitleResponse.Segment(0, 3, "Hi.")),
                List.of(new SubtitleResponse.Word(" ", 0.5, 0.9), new SubtitleResponse.Word("Hi", 1.0, 1.4)));

        assertEquals(List.of(new TimedWord("Hi.", 1_000_000, 1_400_000)),
                WindowTranscript.from(window, response).words());
    }

    @Test
    void onlyCoreWordsAreKeptAndTimesBecomeMediaTime() {
        // Upload starts at 11 s; core is 12 s to 24 s (1 s overlap before it)
        AudioWindow window = new AudioWindow(1, 12_000_000, 24_000_000, 11_000_000, new byte[0]);
        SubtitleResponse response = new SubtitleResponse(14.0, true,
                List.of(new SubtitleResponse.Segment(0.0, 14.0, "edge. Inside here. Tail")),
                List.of(new SubtitleResponse.Word("edge", 0.2, 0.8),
                        new SubtitleResponse.Word("Inside", 1.2, 1.6),
                        new SubtitleResponse.Word("here", 1.7, 2.0),
                        new SubtitleResponse.Word("Tail", 13.2, 13.6)));

        WindowTranscript transcript = WindowTranscript.from(window, response);

        assertEquals(List.of(new TimedWord("Inside", 12_200_000, 12_600_000),
                new TimedWord("here.", 12_700_000, 13_000_000)), transcript.words());
        assertEquals(true, transcript.cached());
    }
}
