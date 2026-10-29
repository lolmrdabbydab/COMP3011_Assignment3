/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver.api;

import java.util.List;

import comp3011.subtitleserver.transcription.Transcript;

/**
 * JSON body of {@code POST /api/v1/subtitles}: what the player needs to time and display subtitles.
 *
 * <p>All times are seconds from the start of the uploaded audio; the player adds the window's media offset. Segments
 * carry the punctuated text, words carry the fine timing (they arrive without punctuation).
 *
 * @param durationSeconds length of the uploaded audio
 * @param cached          true when served from the server cache instead of a new transcription
 * @param segments        speech segments that passed the non-speech filter
 * @param words           words inside those segments
 */
public record SubtitleResponse(double durationSeconds, boolean cached, List<Segment> segments, List<Word> words) {

    /**
     * A phrase with its punctuated text.
     *
     * @param start start time in seconds
     * @param end   end time in seconds
     * @param text  the phrase, punctuated
     */
    public record Segment(double start, double end, String text) {
    }

    /**
     * A single word.
     *
     * @param word  the word, unpunctuated
     * @param start start time in seconds
     * @param end   end time in seconds
     */
    public record Word(String word, double start, double end) {
    }

    /**
     * Builds the response from an already filtered transcript.
     *
     * @param transcript speech-only transcript
     * @param cached     whether it came from the cache
     * @return the response body
     */
    public static SubtitleResponse from(Transcript transcript, boolean cached) {
        return new SubtitleResponse(transcript.durationSeconds(), cached,
                transcript.segments().stream().map(s -> new Segment(s.start(), s.end(), s.text())).toList(),
                transcript.words().stream().map(w -> new Word(w.word(), w.start(), w.end())).toList());
    }
}
