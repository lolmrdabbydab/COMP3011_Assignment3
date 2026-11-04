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
 * The subtitle service refused the request (e.g. its API key was rejected): retrying soon won't help.
 */
public class SubtitlesRejectedException extends RuntimeException {

    /**
     * Creates the exception.
     *
     * @param message what the service refused
     */
    public SubtitlesRejectedException(String message) {
        super(message);
    }
}
