/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitles;

import java.util.ArrayList;
import java.util.List;

/**
 * The words of one audio window, punctuated and moved into media time, keeping only words owned by the window's core
 * (blank words, which the service occasionally returns over silence, are dropped).
 *
 * @param index  window index
 * @param words  display words in media time, in order
 * @param cached whether it took no new transcription (a server cache hit, or no sound to transcribe)
 */
public record WindowTranscript(int index, List<TimedWord> words, boolean cached) {

    /**
     * Copies the word list so the transcript stays immutable when shared between threads.
     */
    public WindowTranscript {
        words = List.copyOf(words);
    }

    /**
     * Converts a server response for {@code window} into media-time words.
     *
     * @param window   the uploaded window
     * @param response the server's answer, timed from the start of the upload
     * @return words whose midpoint lies in the window's core
     */
    public static WindowTranscript from(AudioWindow window, SubtitleResponse response) {
        StringBuilder segmentText = new StringBuilder();
        response.segments().forEach(segment -> segmentText.append(segment.text()).append(' '));
        List<String> bare = response.words().stream().map(SubtitleResponse.Word::word).toList();
        List<String> display = PunctuationAligner.punctuate(segmentText.toString(), bare);
        List<TimedWord> words = new ArrayList<>();
        for (int i = 0; i < bare.size(); i++) {
            SubtitleResponse.Word word = response.words().get(i);
            TimedWord timed = new TimedWord(display.get(i), toMediaUs(window, word.start()),
                    toMediaUs(window, word.end()));
            boolean ownedByCore = timed.midpointUs() >= window.coreStartUs() && timed.midpointUs() < window.coreEndUs();
            if (ownedByCore && !timed.text().isBlank()) {
                words.add(timed);
            }
        }
        return new WindowTranscript(window.index(), words, response.cached());
    }

    private static long toMediaUs(AudioWindow window, double secondsIntoUpload) {
        return window.audioStartUs() + Math.round(secondsIntoUpload * 1_000_000);
    }
}
