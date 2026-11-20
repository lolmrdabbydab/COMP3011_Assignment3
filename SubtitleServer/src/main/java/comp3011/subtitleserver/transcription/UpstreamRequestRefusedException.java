/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver.transcription;

/**
 * The provider refused this particular request (e.g. audio it can't process) although it accepted the key.
 *
 * <p>Never retried, like every {@link UpstreamRejectedException}, but maps to HTTP 422 so only a refused key is ever
 * reported to the user as a key problem.
 */
public class UpstreamRequestRefusedException extends UpstreamRejectedException {

    /**
     * Creates the exception with a client-safe message.
     *
     * @param message what the provider refused, without secrets
     * @param cause   the underlying failure, kept for server logs
     */
    public UpstreamRequestRefusedException(String message, Throwable cause) {
        super(message, cause);
    }
}
