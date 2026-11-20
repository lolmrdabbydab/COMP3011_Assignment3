/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitles;

/**
 * The subtitle service couldn't process this request, for a reason other than its API key: retry slowly.
 *
 * <p>Kept separate from {@link SubtitlesRejectedException} so only a refused key ever blames the key.
 */
public class SubtitlesFailedException extends RuntimeException {

    /**
     * Creates the exception.
     *
     * @param message what failed
     */
    public SubtitlesFailedException(String message) {
        super(message);
    }
}
