/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver.api;

/**
 * JSON body of {@code GET /api/v1/global/usage}, exactly {@code {"usage": s}} as the brief specifies.
 *
 * @param usage cumulative transcription seconds as a floating point number
 */
public record UsageResponse(double usage) {
}
