/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitles;

import java.io.IOException;

/**
 * The media file is readable but its sound can't be decoded, so the drive is not to blame.
 *
 * <p>A plain {@link IOException} from a {@link WindowSource} means the media itself can't be read.
 */
public class AudioUnreadableException extends IOException {

    /**
     * Creates the exception.
     *
     * @param message what could not be decoded
     * @param cause   the decoder's failure
     */
    public AudioUnreadableException(String message, Throwable cause) {
        super(message, cause);
    }
}
