/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver.transcription;

import java.util.List;

import comp3011.subtitleserver.transcription.Transcript.Segment;
import comp3011.subtitleserver.transcription.Transcript.Word;

/**
 * Removes segments the model itself considers non-speech, together with their words.
 *
 * <p>Brief rule: a segment is not displayed when {@code no_speech_prob > 0.6} AND {@code avg_logprob < -1.0} — both
 * must hold (confirmed on the course forum), otherwise it is kept. A word is dropped only when its midpoint falls
 * inside a dropped segment and inside no kept one. Pure functions over immutable transcripts, so thread-safe.
 */
public final class SegmentFilter {

    // -= Variables =-
    static final double NO_SPEECH_THRESHOLD = 0.6;
    static final double LOG_PROBABILITY_THRESHOLD = -1.0;

    private SegmentFilter() {
    }

    // -= Functions =-
    /**
     * Applies the brief's silence rule to one segment.
     *
     * @param segment a transcript segment
     * @return true when the segment should not be shown as a subtitle
     */
    public static boolean isNonSpeech(Segment segment) {
        return segment.noSpeechProbability() > NO_SPEECH_THRESHOLD
                && segment.averageLogProbability() < LOG_PROBABILITY_THRESHOLD;
    }

    /**
     * Returns the transcript without non-speech segments and the words they contain.
     *
     * @param transcript the provider's full transcript
     * @return the same transcript when nothing is dropped, otherwise a filtered copy (duration and billing unchanged)
     */
    public static Transcript keepSpeech(Transcript transcript) {
        List<Segment> dropped = transcript.segments().stream().filter(SegmentFilter::isNonSpeech).toList();
        if (dropped.isEmpty()) {
            return transcript;
        }
        List<Segment> kept = transcript.segments().stream().filter(segment -> !isNonSpeech(segment)).toList();
        List<Word> words = transcript.words().stream()
                .filter(word -> !contains(dropped, word) || contains(kept, word))
                .toList();
        return new Transcript(transcript.durationSeconds(), transcript.billedSeconds(), kept, words);
    }

    // Midpoint test tolerates word timings that overrun a segment edge slightly
    private static boolean contains(List<Segment> segments, Word word) {
        double midpoint = (word.start() + word.end()) / 2;
        return segments.stream().anyMatch(segment -> midpoint >= segment.start() && midpoint <= segment.end());
    }
}
