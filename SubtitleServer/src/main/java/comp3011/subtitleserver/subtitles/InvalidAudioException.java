/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver.subtitles;

/**
 * The uploaded audio is not a usable WAV file; maps to HTTP 400 and is never sent to OpenAI.
 */
public class InvalidAudioException extends RuntimeException {

    /**
     * Creates the exception.
     *
     * @param message what is wrong with the upload
     */
    public InvalidAudioException(String message) {
        super(message);
    }
}
