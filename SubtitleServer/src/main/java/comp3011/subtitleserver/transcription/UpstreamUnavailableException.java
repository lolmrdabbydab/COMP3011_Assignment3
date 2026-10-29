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
 * The transcription provider could not answer right now: network down, timeout, rate limit or a server-side error.
 *
 * <p>Always means "try again later" and maps to HTTP 503 with {@code Retry-After}. Kept separate from
 * {@link UpstreamRejectedException} so a retryable outage is never reported as an invalid request, or the reverse.
 */
public class UpstreamUnavailableException extends RuntimeException {

    /**
     * Creates the exception with a client-safe message.
     *
     * @param message what went wrong, without secrets or raw provider payloads
     * @param cause   the underlying failure, kept for server logs
     */
    public UpstreamUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
