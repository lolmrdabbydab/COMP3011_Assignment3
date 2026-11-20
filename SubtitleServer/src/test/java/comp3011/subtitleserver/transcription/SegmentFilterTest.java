/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
// Written by Claude to speed up the testing process
package comp3011.subtitleserver.transcription;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import comp3011.subtitleserver.transcription.Transcript.Segment;
import comp3011.subtitleserver.transcription.Transcript.Word;

/**
 * The brief's non-speech rule: drop a segment only when {@code no_speech_prob > 0.6} AND {@code avg_logprob < -1.0}.
 */
class SegmentFilterTest {

    @ParameterizedTest(name = "no_speech_prob {0}, avg_logprob {1} -> non-speech {2}")
    @CsvSource({
            "0.7, -1.5, true",   // both conditions hold
            "0.7, -0.5, false",  // only no-speech is high
            "0.3, -1.5, false",  // only confidence is low
            "0.3, -0.5, false",  // neither
            "0.6, -1.5, false",  // boundary: 0.6 is not > 0.6
            "0.7, -1.0, false"   // boundary: -1.0 is not < -1.0
    })
    void bothConditionsMustHold(double noSpeech, double logProbability, boolean expected) {
        assertThat(SegmentFilter.isNonSpeech(new Segment(0, 1, "x", noSpeech, logProbability))).isEqualTo(expected);
    }

    @Test
    void dropsNonSpeechSegmentsAndTheirWordsButKeepsUsage() {
        Segment speech = new Segment(0.0, 2.0, "Run! Run!", 0.1, -0.3);
        Segment noise = new Segment(3.0, 5.0, "Thank you.", 0.9, -1.5);
        Transcript transcript = new Transcript(6.0, 6.0, List.of(speech, noise),
                List.of(new Word("Run", 0.2, 0.8), new Word("Run", 1.0, 1.6), new Word("Thank", 3.1, 3.5)));

        Transcript filtered = SegmentFilter.keepSpeech(transcript);

        assertThat(filtered.segments()).containsExactly(speech);
        assertThat(filtered.words()).extracting(Word::word).containsExactly("Run", "Run");
        assertThat(filtered.billedSeconds()).isEqualTo(6.0);
    }

    @Test
    void returnsTheSameTranscriptWhenEverythingIsSpeech() {
        Transcript transcript = new Transcript(2.0, 2.0, List.of(new Segment(0, 2, "Hi.", 0.1, -0.2)),
                List.of(new Word("Hi", 0.1, 0.5)));

        assertThat(SegmentFilter.keepSpeech(transcript)).isSameAs(transcript);
    }
}
