/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitles;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * JSON body returned by the subtitle server's {@code POST /api/v1/subtitles}; times are seconds from the start of the
 * uploaded audio.
 *
 * @param durationSeconds length of the uploaded audio
 * @param cached          whether the server answered from its cache
 * @param segments        punctuated phrases that passed the server's non-speech filter
 * @param words           bare words with timings
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SubtitleResponse(double durationSeconds, boolean cached, List<Segment> segments, List<Word> words) {

    /**
     * Null lists from the JSON become empty lists.
     */
    public SubtitleResponse {
        segments = segments == null ? List.of() : List.copyOf(segments);
        words = words == null ? List.of() : List.copyOf(words);
    }

    /**
     * A punctuated phrase.
     *
     * @param start start in seconds
     * @param end   end in seconds
     * @param text  phrase text
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Segment(double start, double end, String text) {
    }

    /**
     * A bare word.
     *
     * @param word  the word
     * @param start start in seconds
     * @param end   end in seconds
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Word(String word, double start, double end) {
    }
}
