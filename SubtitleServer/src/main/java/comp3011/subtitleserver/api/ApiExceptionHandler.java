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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import comp3011.subtitleserver.subtitles.InvalidAudioException;
import comp3011.subtitleserver.transcription.UpstreamRejectedException;
import comp3011.subtitleserver.transcription.UpstreamRequestRefusedException;
import comp3011.subtitleserver.transcription.UpstreamUnavailableException;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Maps every failure to one HTTP status and an {@link ErrorResponse} body.
 *
 * <p>Contract the player relies on: 503 + {@code Retry-After} means "temporarily unavailable, retry later"; 502 means
 * the provider refused the API key; 422 means it refused this audio; other 4xx mean the player sent something wrong.
 * These are never merged, so a client can't mistake an outage for a bad request or blame the key for either. Messages
 * are client-safe (no keys, no raw provider bodies).
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    // -= Variables =-
    static final String RETRY_AFTER_SECONDS = "2";
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    // -= Functions =-
    /**
     * Provider unreachable, timed out, rate-limited or busy: retryable.
     *
     * @param e       the failure
     * @param request the current request
     * @return 503 with {@code Retry-After}
     */
    @ExceptionHandler(UpstreamUnavailableException.class)
    public ResponseEntity<ErrorResponse> upstreamUnavailable(UpstreamUnavailableException e,
            HttpServletRequest request) {
        log.warn("Transcription unavailable: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS)
                .body(body(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage(), request));
    }

    /**
     * Provider refused the API key: not retryable.
     *
     * @param e       the failure
     * @param request the current request
     * @return 502
     */
    @ExceptionHandler(UpstreamRejectedException.class)
    public ResponseEntity<ErrorResponse> upstreamRejected(UpstreamRejectedException e, HttpServletRequest request) {
        log.error("Transcription rejected: {}", e.getMessage());
        return error(HttpStatus.BAD_GATEWAY, e.getMessage(), request);
    }

    /**
     * Provider refused this request but not the key: not retryable, and not a key problem.
     *
     * @param e       the failure
     * @param request the current request
     * @return 422
     */
    @ExceptionHandler(UpstreamRequestRefusedException.class)
    public ResponseEntity<ErrorResponse> requestRefused(UpstreamRequestRefusedException e,
            HttpServletRequest request) {
        log.error("Transcription request refused: {}", e.getMessage());
        return error(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage(), request);
    }

    /**
     * Upload is not a WAV file.
     *
     * @param e       the failure
     * @param request the current request
     * @return 400
     */
    @ExceptionHandler(InvalidAudioException.class)
    public ResponseEntity<ErrorResponse> invalidAudio(InvalidAudioException e, HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, e.getMessage(), request);
    }

    /**
     * No {@code audio} part in the request.
     *
     * @param e       the failure
     * @param request the current request
     * @return 400
     */
    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<ErrorResponse> missingPart(MissingServletRequestPartException e,
            HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, "Missing multipart part '" + e.getRequestPartName() + "'", request);
    }

    /**
     * Upload larger than the configured limit.
     *
     * @param e       the failure
     * @param request the current request
     * @return 413
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResponse> tooLarge(MaxUploadSizeExceededException e, HttpServletRequest request) {
        return error(HttpStatus.PAYLOAD_TOO_LARGE, "Audio upload is too large", request);
    }

    /**
     * Body is not readable multipart data.
     *
     * @param e       the failure
     * @param request the current request
     * @return 400
     */
    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<ErrorResponse> badMultipart(MultipartException e, HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, "Request must be multipart/form-data with an 'audio' part", request);
    }

    /**
     * Wrong content type.
     *
     * @param e       the failure
     * @param request the current request
     * @return 415
     */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ErrorResponse> unsupportedMediaType(HttpMediaTypeNotSupportedException e,
            HttpServletRequest request) {
        return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Use multipart/form-data with an 'audio' part", request);
    }

    /**
     * Wrong HTTP method on a known path.
     *
     * @param e       the failure
     * @param request the current request
     * @return 405
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ErrorResponse> wrongMethod(HttpRequestMethodNotSupportedException e,
            HttpServletRequest request) {
        return error(HttpStatus.METHOD_NOT_ALLOWED, e.getMessage(), request);
    }

    /**
     * Unknown path: a plain 404, kept ahead of the catch-all so it isn't turned into a 500.
     *
     * @return 404 with no body
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Void> noRoute() {
        return ResponseEntity.notFound().build();
    }

    /**
     * Anything unexpected: logged in full on the server, generic message to the client.
     *
     * @param e       the failure
     * @param request the current request
     * @return 500
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> unexpected(Exception e, HttpServletRequest request) {
        log.error("Unhandled exception on {}", request.getRequestURI(), e);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected server error occurred", request);
    }

    private static ResponseEntity<ErrorResponse> error(HttpStatus status, String message,
            HttpServletRequest request) {
        return ResponseEntity.status(status).body(body(status, message, request));
    }

    private static ErrorResponse body(HttpStatus status, String message, HttpServletRequest request) {
        return new ErrorResponse(Instant.now(), status.value(), status.getReasonPhrase(), message,
                request.getRequestURI());
    }
}
