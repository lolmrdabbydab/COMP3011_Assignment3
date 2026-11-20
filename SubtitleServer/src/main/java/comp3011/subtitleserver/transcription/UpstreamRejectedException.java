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
 * The transcription provider refused the request (bad key, unsupported audio, malformed request).
 *
 * <p>Retrying the same request won't help, so it is never retried. A refused key maps to HTTP 502, any other refusal
 * ({@link UpstreamRequestRefusedException}) to 422. See
 * {@link UpstreamUnavailableException} for the retryable case.
 */
public class UpstreamRejectedException extends RuntimeException {

    /**
     * Creates the exception with a client-safe message.
     *
     * @param message what the provider rejected, without secrets
     * @param cause   the underlying failure, kept for server logs
     */
    public UpstreamRejectedException(String message, Throwable cause) {
        super(message, cause);
    }
}
