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
 * The subtitle service can't answer right now (server down, network lost, timeout, provider outage): retry later.
 *
 * <p>Kept separate from {@link SubtitlesRejectedException} so an outage is never treated as a bad request.
 */
public class SubtitlesUnavailableException extends RuntimeException {

    /**
     * Creates the exception.
     *
     * @param message what went wrong
     * @param cause   the underlying failure, or null
     */
    public SubtitlesUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
