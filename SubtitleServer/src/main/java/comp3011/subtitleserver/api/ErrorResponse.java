/*
 * Created for Adelaide University COMP3011 Assignment 1, adapted for Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver.api;

import java.time.Instant;

/**
 * Error body shared by every endpoint, so clients can always read a status and a client-safe message.
 *
 * @param timestamp when the error happened
 * @param status    HTTP status code
 * @param error     HTTP reason phrase
 * @param message   what went wrong, never containing secrets
 * @param path      request path
 */
public record ErrorResponse(Instant timestamp, int status, String error, String message, String path) {
}
