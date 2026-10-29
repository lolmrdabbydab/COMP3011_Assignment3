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

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Wire shape of OpenAI's {@code verbose_json} transcription response; only the fields we use are mapped.
 *
 * <p>Field names were confirmed against real {@code whisper-1} responses (2026-11-18): {@code duration},
 * {@code usage.seconds}, {@code segments[].no_speech_prob / avg_logprob}, {@code words[]}. Unknown fields are ignored.
 *
 * @param duration audio length in seconds
 * @param usage    billing information, {@code {"type": "duration", "seconds": N}}
 * @param segments phrase-level segments
 * @param words    word timings (no punctuation)
 */
record OpenAiTranscriptionResponse(Double duration, Usage usage, List<SegmentJson> segments, List<WordJson> words) {

    /**
     * Billing block of the response.
     *
     * @param type    usage kind, {@code "duration"} for audio models
     * @param seconds whole seconds billed
     */
    record Usage(String type, Double seconds) {
    }

    /**
     * One segment as sent by OpenAI.
     *
     * @param start        start time in seconds
     * @param end          end time in seconds
     * @param text         segment text with a leading space
     * @param noSpeechProb probability of no speech
     * @param avgLogprob   average token log-probability
     */
    record SegmentJson(double start, double end, String text, @JsonProperty("no_speech_prob") double noSpeechProb,
            @JsonProperty("avg_logprob") double avgLogprob) {
    }

    /**
     * One word as sent by OpenAI.
     *
     * @param word  the word
     * @param start start time in seconds
     * @param end   end time in seconds
     */
    record WordJson(String word, double start, double end) {
    }

    /**
     * Converts to the provider-neutral transcript; billed seconds fall back to the duration if usage is absent.
     *
     * @return the transcript, timed from the start of the uploaded audio
     * @throws IllegalStateException if the response lacks a duration (an unexpected contract change, so fail loudly)
     */
    Transcript toTranscript() {
        if (duration == null) {
            throw new IllegalStateException("OpenAI verbose_json response had no duration");
        }
        double billed = usage != null && usage.seconds() != null ? usage.seconds() : duration;
        List<Transcript.Segment> segmentList = segments == null ? List.of() : segments.stream()
                .map(s -> new Transcript.Segment(s.start(), s.end(), s.text() == null ? "" : s.text().strip(),
                        s.noSpeechProb(), s.avgLogprob()))
                .toList();
        List<Transcript.Word> wordList = words == null ? List.of() : words.stream()
                .map(w -> new Transcript.Word(w.word().strip(), w.start(), w.end()))
                .toList();
        return new Transcript(duration, billed, segmentList, wordList);
    }
}
