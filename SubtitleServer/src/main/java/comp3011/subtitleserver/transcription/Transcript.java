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

/**
 * One transcribed audio upload: the text with segment and word timings, plus what it cost.
 *
 * <p>Times are seconds from the start of the uploaded audio, never media time, so a transcript depends only on the
 * audio bytes (the player adds the window's media offset). Immutable (lists copied), so it can be shared between
 * threads and, later, stored in a cache.
 *
 * @param durationSeconds length of the audio as measured by the service
 * @param billedSeconds   seconds the service counted as usage for this call
 * @param segments        phrase-level segments, with punctuation and confidence values
 * @param words           individual words with timings; the service returns these without punctuation
 */
public record Transcript(double durationSeconds, double billedSeconds, List<Segment> segments, List<Word> words) {

    /**
     * Copies both lists so later changes to the caller's lists can't leak into a shared transcript.
     */
    public Transcript {
        segments = List.copyOf(segments);
        words = List.copyOf(words);
    }

    /**
     * A phrase-level piece of the transcript.
     *
     * @param start              start time in seconds
     * @param end                end time in seconds
     * @param text               segment text, including punctuation
     * @param noSpeechProbability the model's probability that this part contains no speech
     * @param averageLogProbability mean token log-probability; lower means less confident
     */
    public record Segment(double start, double end, String text, double noSpeechProbability,
            double averageLogProbability) {
    }

    /**
     * A single recognised word.
     *
     * @param word  the word, without surrounding punctuation
     * @param start start time in seconds
     * @param end   end time in seconds
     */
    public record Word(String word, double start, double end) {
    }
}
